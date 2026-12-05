package com.schoolbustracker.icc.presentation.department

import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.schoolbustracker.icc.di.AppContainer
import com.schoolbustracker.icc.di.appContainer
import com.schoolbustracker.icc.domain.models.Bus
import com.schoolbustracker.icc.domain.models.BusLocation
import com.schoolbustracker.icc.domain.models.BusRoute
import com.schoolbustracker.icc.domain.models.DriverStatus
import com.schoolbustracker.icc.domain.models.SosAlert
import com.schoolbustracker.icc.domain.models.Trip
import com.schoolbustracker.icc.domain.models.TripStatus
import com.schoolbustracker.icc.domain.models.UserProfile
import com.schoolbustracker.icc.utils.UiState
import com.schoolbustracker.icc.utils.asUiState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

/**
 * Activity-scoped live data for the Department dashboard, shared by its screens so each Firestore / RTDB
 * listener exists once. Every query is scoped to the Department's own institution (rules require it).
 * Listeners stop 5 s after the last screen stops observing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DepartmentData(c: AppContainer) : ViewModel() {
    val institutionId: String = c.session.granted?.profile?.institutionId.orEmpty()
    private val retry = MutableStateFlow(0)

    private fun <T> live(source: (String) -> Flow<T>): StateFlow<UiState<T>> =
        retry.flatMapLatest { if (institutionId.isBlank()) flowOf(UiState.Loading) else source(institutionId).asUiState() }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

    val buses: StateFlow<UiState<List<Bus>>> = live { c.fleetRepository.observeBuses(it) }
    val routes: StateFlow<UiState<List<BusRoute>>> = live { c.fleetRepository.observeRoutes(it) }
    val students: StateFlow<UiState<List<UserProfile>>> = live { c.memberRepository.observeMembers(it, "student") }
    val drivers: StateFlow<UiState<List<UserProfile>>> = live { c.memberRepository.observeMembers(it, "driver") }
    val pending: StateFlow<UiState<List<UserProfile>>> = live { c.memberRepository.observePendingRegistrations(it) }
    val activeTrips: StateFlow<UiState<List<Trip>>> = live { c.tripRepository.observeTripsByStatus(it, TripStatus.ACTIVE) }
    val completedTrips: StateFlow<UiState<List<Trip>>> = live { c.tripRepository.observeTripsByStatus(it, TripStatus.COMPLETED) }
    val busLocations: StateFlow<UiState<Map<String, BusLocation>>> = live { c.liveRepository.observeInstitutionBusLocations(it) }
    val driverStatus: StateFlow<UiState<Map<String, DriverStatus>>> = live { c.liveRepository.observeInstitutionDriverStatus(it) }
    val sos: StateFlow<UiState<List<SosAlert>>> = live { c.sosRepository.observeInstitutionAlerts(it) }

    fun retry() { retry.value++ }
}

fun Fragment.departmentData() = activityViewModels<DepartmentData> {
    viewModelFactory { initializer { DepartmentData(requireContext().appContainer) } }
}

/** Shared helpers for department screens. */
object Dept {
    fun isOpenSos(a: SosAlert) = a.status.lowercase() != "resolved"
    fun busLive(loc: BusLocation?, now: Long) =
        loc != null && loc.isActive && com.schoolbustracker.icc.domain.logic.FreshnessPolicy.of(loc.lastUpdate, now) == com.schoolbustracker.icc.domain.logic.Freshness.LIVE
}
