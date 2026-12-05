package com.schoolbustracker.icc.presentation.notifications

import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.app.NotificationManagerCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.schoolbustracker.icc.R
import com.schoolbustracker.icc.databinding.FragmentListBinding
import com.schoolbustracker.icc.di.AppContainer
import com.schoolbustracker.icc.domain.models.AccessState
import com.schoolbustracker.icc.domain.models.AppNotification
import com.schoolbustracker.icc.domain.repositories.NotificationFeed
import com.schoolbustracker.icc.presentation.common.Formatters
import com.schoolbustracker.icc.presentation.common.ListScreen
import com.schoolbustracker.icc.presentation.common.Row
import com.schoolbustracker.icc.presentation.common.appViewModels
import com.schoolbustracker.icc.presentation.common.collectWhileStarted
import com.schoolbustracker.icc.utils.UiState
import com.schoolbustracker.icc.utils.asUiState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationsViewModel(c: AppContainer) : ViewModel() {
    private val retry = MutableStateFlow(0)
    val feed: StateFlow<UiState<NotificationFeed>> =
        combine(retry, c.session.state.filterIsInstance<AccessState.Granted>()
            .map { Triple(it.profile.uid, it.profile.institutionId, it.profile.rawRole) }.distinctUntilChanged()) { _, k -> k }
            .flatMapLatest { (uid, inst, role) -> c.notificationRepository.observe(uid, inst, role).asUiState() }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

    fun retry() { retry.value++ }
}

/** Notification center shared by all three roles (records filtered to the user's role). */
class NotificationsFragment : Fragment() {
    private var _b: FragmentListBinding? = null
    private val b get() = _b!!
    private val vm by appViewModels { NotificationsViewModel(it) }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentListBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val screen = ListScreen(b) { row -> (row.key as? AppNotification)?.let(::showFull) }
        collectWhileStarted(vm.feed) { ui ->
            val rows = when (ui) {
                is UiState.Success -> UiState.Success(ui.data.items.map(::row))
                is UiState.Error -> ui
                UiState.Loading -> UiState.Loading
            }
            val f = ui.dataOrNull
            val notice = when {
                !notificationsEnabled() -> getString(R.string.enable_notifications)
                f?.fromCache == true -> getString(R.string.notifications_cached)
                (f?.failedSources ?: 0) > 0 -> getString(R.string.notifications_partial)
                else -> null
            }
            screen.summary(notice)
            screen.render(rows, getString(R.string.no_notifications), getString(R.string.no_notifications_message), vm::retry)
        }
    }

    private fun notificationsEnabled(): Boolean =
        Build.VERSION.SDK_INT < 24 || NotificationManagerCompat.from(requireContext()).areNotificationsEnabled()

    private fun row(n: AppNotification) = Row(
        id = n.id,
        title = n.title,
        subtitle = n.message,
        meta = Formatters.dateTime(requireContext(), n.createdAt),
        status = Formatters.statusLabel(n.type),
        statusColor = requireContext().getColor(
            when (n.type.lowercase()) { "alert", "emergency", "sos" -> R.color.sbt_danger; "announcement" -> R.color.sbt_info; else -> R.color.sbt_text_secondary },
        ),
        icon = R.drawable.ic_notifications,
        key = n,
    )

    private fun showFull(n: AppNotification) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(n.title)
            .setMessage(n.message + "\n\n" + Formatters.dateTime(requireContext(), n.createdAt))
            .setPositiveButton(R.string.close, null)
            .show()
    }

    override fun onDestroyView() { super.onDestroyView(); _b = null }
}
