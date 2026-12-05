package com.schoolbustracker.icc.presentation.pending

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.schoolbustracker.icc.R
import com.schoolbustracker.icc.databinding.FragmentGateBinding
import com.schoolbustracker.icc.di.AppContainer
import com.schoolbustracker.icc.domain.models.AccessState
import com.schoolbustracker.icc.domain.models.PublicInstitution
import com.schoolbustracker.icc.domain.models.RestrictReason
import com.schoolbustracker.icc.presentation.auth.GoogleSignIn
import com.schoolbustracker.icc.presentation.common.appViewModels
import com.schoolbustracker.icc.presentation.common.collectWhileStarted
import com.schoolbustracker.icc.presentation.common.container
import com.schoolbustracker.icc.presentation.common.snack
import com.schoolbustracker.icc.utils.ErrorMessages
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class GateViewModel(private val c: AppContainer) : ViewModel() {
    val busy = MutableStateFlow(false)
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    fun refresh() = c.session.refresh()

    fun loadInstitutions(onResult: (List<PublicInstitution>?, Throwable?) -> Unit) {
        busy.value = true
        viewModelScope.launch {
            try { onResult(c.authRepository.listPublicInstitutions(), null) } catch (e: Exception) { onResult(null, e) } finally { busy.value = false }
        }
    }

    fun request(inst: PublicInstitution, onError: (Throwable) -> Unit, onDone: () -> Unit) {
        busy.value = true
        viewModelScope.launch {
            try { c.authRepository.requestInstitution(inst.id); onDone() } catch (e: Exception) { onError(e) } finally { busy.value = false }
        }
    }

    fun logout(appContext: android.content.Context) {
        busy.value = true
        c.appScope.launch { c.logout(); GoogleSignIn.clear(appContext) }
    }
}

/** Pending Assignment / Access Restricted / Use the Admin Website / safe error screens. */
class GateFragment : Fragment() {
    private var _b: FragmentGateBinding? = null
    private val b get() = _b!!
    private val vm by appViewModels { GateViewModel(it) }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentGateBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        b.logout.setOnClickListener { vm.logout(requireContext().applicationContext) }
        collectWhileStarted(vm.busy) { b.progress.visibility = if (it) View.VISIBLE else View.INVISIBLE }
        collectWhileStarted(container.session.state) { render(it) }
    }

    private fun render(state: AccessState) {
        b.detailsCard.isVisible = false
        b.secondaryAction.isVisible = false
        b.primaryAction.isVisible = true
        when (state) {
            is AccessState.Pending -> {
                b.icon.setImageResource(R.drawable.ic_pending)
                b.title.setText(R.string.pending_title)
                b.message.setText(R.string.pending_message)
                val inst = state.profile.requestedInstitutionName
                b.detailsCard.isVisible = true
                b.details.text = getString(
                    R.string.pending_details,
                    state.profile.displayName, state.profile.email,
                    inst ?: getString(R.string.not_selected),
                )
                b.primaryAction.setText(R.string.check_status)
                b.primaryAction.setOnClickListener { vm.refresh(); snack(R.string.checking_status) }
                b.secondaryAction.isVisible = true
                b.secondaryAction.setText(R.string.change_institution)
                b.secondaryAction.setOnClickListener { pickInstitution() }
            }
            is AccessState.Restricted -> {
                b.icon.setImageResource(R.drawable.ic_lock)
                b.title.setText(R.string.restricted_title)
                b.message.setText(
                    when (state.reason) {
                        RestrictReason.SUSPENDED -> R.string.restricted_suspended
                        RestrictReason.INACTIVE -> R.string.restricted_inactive
                        RestrictReason.REJECTED -> R.string.restricted_rejected
                        RestrictReason.INSTITUTION_INACTIVE -> R.string.restricted_institution_inactive
                        RestrictReason.INSTITUTION_MISSING -> R.string.restricted_institution_missing
                        RestrictReason.ACCOUNT_DISABLED -> R.string.restricted_disabled
                    },
                )
                b.primaryAction.setText(R.string.check_again)
                b.primaryAction.setOnClickListener { vm.refresh(); snack(R.string.checking_status) }
                if (state.reason == RestrictReason.REJECTED) {
                    b.secondaryAction.isVisible = true
                    b.secondaryAction.setText(R.string.request_other_institution)
                    b.secondaryAction.setOnClickListener { pickInstitution() }
                }
            }
            AccessState.UseWebsite -> {
                b.icon.setImageResource(R.drawable.ic_web)
                b.title.setText(R.string.use_website_title)
                b.message.setText(R.string.use_website_message)
                b.primaryAction.setText(R.string.open_admin_website)
                b.primaryAction.setOnClickListener {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(getString(R.string.admin_website_url)))) }
                }
            }
            is AccessState.Error -> {
                b.icon.setImageResource(R.drawable.ic_warning)
                b.title.setText(R.string.state_error_title)
                b.message.text = state.message
                b.primaryAction.setText(R.string.retry)
                b.primaryAction.setOnClickListener { vm.refresh() }
            }
            else -> Unit
        }
    }

    private fun pickInstitution() {
        if (!container.connectivity.isOnline) { snack(R.string.error_network); return }
        vm.loadInstitutions { list, err ->
            if (_b == null) return@loadInstitutions
            if (err != null || list == null) { snack(ErrorMessages.of(requireContext(), err)); return@loadInstitutions }
            if (list.isEmpty()) { snack(R.string.no_institutions); return@loadInstitutions }
            val adapter = ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, list)
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.choose_institution)
                .setAdapter(adapter) { _, which ->
                    vm.request(list[which], { e -> if (_b != null) snack(ErrorMessages.of(requireContext(), e)) }) {
                        if (_b != null) snack(R.string.request_sent)
                    }
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    override fun onDestroyView() { super.onDestroyView(); _b = null }
}
