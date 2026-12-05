package com.schoolbustracker.icc.presentation.profile

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.schoolbustracker.icc.BuildConfig
import com.schoolbustracker.icc.R
import com.schoolbustracker.icc.databinding.DialogEditProfileBinding
import com.schoolbustracker.icc.databinding.FragmentProfileBinding
import com.schoolbustracker.icc.databinding.ItemFieldBinding
import com.schoolbustracker.icc.di.AppContainer
import com.schoolbustracker.icc.domain.logic.Validators
import com.schoolbustracker.icc.domain.models.AccessState
import com.schoolbustracker.icc.domain.models.Role
import com.schoolbustracker.icc.presentation.auth.GoogleSignIn
import com.schoolbustracker.icc.presentation.common.ActionViewModel
import com.schoolbustracker.icc.presentation.common.appViewModels
import com.schoolbustracker.icc.presentation.common.bindEvents
import com.schoolbustracker.icc.presentation.common.collectWhileStarted
import com.schoolbustracker.icc.presentation.common.confirm
import com.schoolbustracker.icc.presentation.common.container
import com.schoolbustracker.icc.presentation.common.pickOne
import com.schoolbustracker.icc.utils.ThemePrefs
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch

/** Implemented by the driver shell so Profile can send a driver with a running trip to the trip screen. */
interface ActiveTripHost { fun openActiveTrip() }

class ProfileViewModel(c: AppContainer) : ActionViewModel(c) {
    val profile = c.session.state.filterIsInstance<AccessState.Granted>()

    fun save(name: String, phone: String) = action(R.string.profile_updated) { c.authRepository.updateOwnProfile(name, phone) }

    fun hasActiveTrip() = c.logout.hasActiveTrip()

    fun logout(appContext: android.content.Context) {
        c.appScope.launch { c.logout(); GoogleSignIn.clear(appContext) }
    }
}

class ProfileFragment : Fragment() {
    private var _b: FragmentProfileBinding? = null
    private val b get() = _b!!
    private val vm by appViewModels { ProfileViewModel(it) }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentProfileBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        b.version.text = getString(R.string.version_x, BuildConfig.VERSION_NAME)
        bindEvents(vm) {}
        collectWhileStarted(vm.busy) { b.progress.visibility = if (it) View.VISIBLE else View.INVISIBLE }
        collectWhileStarted(vm.profile) { render(it) }
        b.theme.setOnClickListener { chooseTheme() }
        b.logout.setOnClickListener { logout() }
    }

    private fun render(g: AccessState.Granted) {
        val p = g.profile
        b.avatar.text = p.displayName.trim().firstOrNull()?.uppercase() ?: "?"
        b.name.text = p.displayName
        b.roleLine.text = "${g.role.label} · ${g.institution.name}"
        val rows = buildList {
            add(getString(R.string.label_email) to p.email)
            add(getString(R.string.label_phone) to p.phone)
            add(getString(R.string.label_role) to g.role.label)
            add(getString(R.string.label_institution) to "${g.institution.name} (${g.institution.typeLabel})")
            if (g.role == Role.STUDENT) {
                add(getString(R.string.label_student_id) to p.studentCode)
                add(getString(R.string.label_pickup) to p.pickupStop)
                add(getString(R.string.label_drop) to p.dropStop)
            }
            if (!p.address.isNullOrBlank()) add(getString(R.string.label_address) to p.address)
        }
        b.fields.removeAllViews()
        rows.forEach { (label, value) ->
            val f = ItemFieldBinding.inflate(layoutInflater, b.fields, false)
            f.fieldLabel.text = label
            f.fieldValue.text = value?.ifBlank { null } ?: getString(R.string.dash)
            b.fields.addView(f.root)
        }
        val note = ItemFieldBinding.inflate(layoutInflater, b.fields, false)
        note.fieldLabel.text = getString(R.string.profile_read_only_note)
        note.fieldValue.visibility = View.GONE
        b.fields.addView(note.root)
        b.edit.setOnClickListener { editProfile(p.name, p.phone.orEmpty()) }
    }

    private fun editProfile(name: String, phone: String) {
        val d = DialogEditProfileBinding.inflate(layoutInflater)
        d.name.setText(name); d.phone.setText(phone)
        d.name.doAfterTextChanged { d.nameLayout.error = null }
        d.phone.doAfterTextChanged { d.phoneLayout.error = null }
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.edit_profile)
            .setView(d.root)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save, null)
            .show()
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val n = d.name.text?.toString().orEmpty().trim()
            val ph = d.phone.text?.toString().orEmpty().trim()
            var ok = true
            if (!Validators.isValidName(n)) { d.nameLayout.error = getString(R.string.error_name); ok = false }
            if (!Validators.isValidPhone(ph)) { d.phoneLayout.error = getString(R.string.error_phone); ok = false }
            if (!ok) return@setOnClickListener
            dialog.dismiss()
            vm.save(n, ph)
        }
    }

    private fun chooseTheme() {
        val modes = listOf(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, AppCompatDelegate.MODE_NIGHT_NO, AppCompatDelegate.MODE_NIGHT_YES)
        val labels = listOf(getString(R.string.theme_system), getString(R.string.theme_light), getString(R.string.theme_dark))
        requireContext().pickOne(getString(R.string.appearance), labels, modes.indexOf(ThemePrefs.mode(requireContext()))) {
            ThemePrefs.set(requireContext(), modes[it])
        }
    }

    private fun logout() {
        if (vm.hasActiveTrip()) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.logout)
                .setMessage(R.string.logout_active_trip)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.go_to_trip) { _, _ -> (activity as? ActiveTripHost)?.openActiveTrip() }
                .show()
            return
        }
        requireContext().confirm(getString(R.string.logout), getString(R.string.logout_confirm), getString(R.string.logout)) {
            b.progress.visibility = View.VISIBLE
            vm.logout(requireContext().applicationContext)
        }
    }

    override fun onDestroyView() { super.onDestroyView(); _b = null }
}
