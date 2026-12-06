package com.schoolbustracker.icc.presentation.driver

import android.annotation.SuppressLint
import android.content.Context
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.schoolbustracker.icc.R
import com.schoolbustracker.icc.data.local.CachedAssignmentEntity
import com.schoolbustracker.icc.di.AppContainer
import com.schoolbustracker.icc.di.appContainer
import com.schoolbustracker.icc.domain.logic.StopCodec
import com.schoolbustracker.icc.domain.models.AccessState
import com.schoolbustracker.icc.domain.models.Bus
import com.schoolbustracker.icc.domain.models.BusRoute
import com.schoolbustracker.icc.domain.models.LatLngPoint
import com.schoolbustracker.icc.domain.models.Trip
import com.schoolbustracker.icc.domain.models.TripStatus
import com.schoolbustracker.icc.domain.models.UserProfile
import com.schoolbustracker.icc.domain.repositories.TripSession
import com.schoolbustracker.icc.domain.usecases.EndTripResult
import com.schoolbustracker.icc.domain.usecases.StartTripResult
import com.schoolbustracker.icc.presentation.common.ActionViewModel
import com.schoolbustracker.icc.presentation.common.UiEvent
import com.schoolbustracker.icc.presentation.common.Formatters
import com.schoolbustracker.icc.services.LocationTrackingService
import com.schoolbustracker.icc.services.TrackingState
import com.schoolbustracker.icc.utils.UiState
import com.schoolbustracker.icc.workers.SyncScheduler
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import com.schoolbustracker.icc.utils.combineLatestByKey
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Calendar

/** What the driver is assigned to (live from Firestore, or the last saved copy when offline). */
data class DriverAssignment(
    val profile: UserProfile,
    val institutionName: String,
    val bus: Bus?,
    val route: BusRoute?,
    val fromCache: Boolean = false,
    val cachedAt: Long? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class DriverViewModel(c: AppContainer) : ActionViewModel(c) {
    private val retry = MutableStateFlow(0)
    private val granted = c.session.state.filterIsInstance<AccessState.Granted>()

    /** The locally persisted running trip (source of truth for tracking on this device). */
    private val _session = MutableStateFlow(c.tripSessionStore.current())
    val session: StateFlow<TripSession?> = _session

    val tracking = TrackingState.state

    val assignment: StateFlow<UiState<DriverAssignment>> = combine(retry, granted) { _, g -> g }
        .distinctUntilChanged { a, b -> a.profile == b.profile && a.institution.name == b.institution.name }
        .flatMapLatest { g ->
            val p = g.profile
            val inst = p.institutionId.orEmpty()
            c.fleetRepository.observeBuses(inst)
                .map { list -> list.firstOrNull { it.id == p.assignedBusId } ?: list.firstOrNull { it.driverId == p.uid } }
                .distinctUntilChanged()
                // Route listener re-attaches only when the bus's route id changes, not on every bus update.
                .combineLatestByKey({ it?.routeId }) { rid -> if (rid == null) flowOf(null) else c.fleetRepository.observeRoute(rid) }
                .map { (bus, route) -> DriverAssignment(p, g.institution.name, bus, route) }
                .onEach { saveCache(it) }
                .map<DriverAssignment, UiState<DriverAssignment>> { UiState.Success(it) }
                .catch { e -> emit(loadCache(p, g.institution.name)?.let { UiState.Success(it) } ?: UiState.Error(e)) }
                .let { f -> flow<UiState<DriverAssignment>> { emit(UiState.Loading); f.collect { emit(it) } } }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

    /** Today's trips of this driver (server active trip included). */
    val todayTrips: StateFlow<List<Trip>> = granted.map { it.profile.uid to it.profile.institutionId.orEmpty() }.distinctUntilChanged()
        .flatMapLatest { (uid, inst) -> c.tripRepository.observeTripsForDriver(inst, uid).catch { emit(emptyList()) } }
        .map { list -> val start = startOfToday(); list.filter { (it.startTime ?: 0L) >= start || it.status == TripStatus.ACTIVE } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun retry() { retry.value++ }
    fun refreshSession() { _session.value = c.tripSessionStore.current() }

    /** Pre-start checks that need the server, then the idempotent start (contract: duplicate prevention). */
    fun start(context: Context, tripType: String) {
        val a = assignment.value.dataOrNull ?: return
        action(null) {
            // Claims must be current so RTDB rules accept bus_locations / active_trips writes.
            c.session.forceTokenRefresh()
            val bus = a.bus
            if (bus != null) {
                val mirrored = c.liveRepository.busAssignmentDriver(bus.id)
                if (mirrored != a.profile.uid) { emit(UiEvent.Message(R.string.live_permission_missing)); return@action }
            }
            val here = currentLocation(context)
            when (val r = c.startTrip(a.profile, bus, a.route, here, tripType)) {
                is StartTripResult.Started -> { LocationTrackingService.start(context); emit(UiEvent.Message(R.string.trip_started)) }
                is StartTripResult.Resumed -> { LocationTrackingService.start(context); emit(UiEvent.Message(R.string.trip_resumed)) }
                is StartTripResult.Blocked -> emit(
                    when (r.reason) {
                        StartTripResult.Reason.NO_BUS -> UiEvent.Message(R.string.no_bus_assigned_message)
                        StartTripResult.Reason.NO_ROUTE -> UiEvent.Message(R.string.no_route_assigned)
                        StartTripResult.Reason.BUS_INACTIVE -> UiEvent.Message(R.string.bus_inactive_block, listOf(Formatters.statusLabel(bus?.status)))
                        StartTripResult.Reason.DUPLICATE_ACTIVE_TRIP -> UiEvent.Message(R.string.duplicate_trip_block, listOf(r.detail ?: "—"))
                        StartTripResult.Reason.NO_INSTITUTION -> UiEvent.Message(R.string.no_institution_block)
                    },
                )
            }
            refreshSession()
        }
    }

    /** Restarts local tracking for a trip this device already started (works offline: RTDB queues writes). */
    fun resume(context: Context) {
        val s = c.tripSessionStore.current() ?: return
        action(R.string.trip_resumed, requireOnline = false) {
            if (c.connectivity.isOnline) {
                c.session.forceTokenRefresh()
                withTimeoutOrNull(8_000) { runCatching { c.trackingRemote.publishTripStart(s) } }
            }
            LocationTrackingService.start(context)
            refreshSession()
        }
    }

    /** Ends the trip; completes even offline (queued + WorkManager re-check, never a duplicate). */
    fun end(context: Context) {
        val s = c.tripSessionStore.current() ?: return
        action(null, requireOnline = false) {
            LocationTrackingService.stop(context)
            val result = c.appScope.let { scope ->
                // Run in the app scope so leaving the screen can't cancel the final write.
                kotlinx.coroutines.withContext(scope.coroutineContext) { c.endTrip(s) }
            }
            when (result) {
                is EndTripResult.Completed -> emit(UiEvent.Message(R.string.trip_ended, listOf(Formatters.distance(result.distanceKm * 1000))))
                is EndTripResult.Queued -> { SyncScheduler.scheduleFinalize(context); emit(UiEvent.Message(R.string.trip_end_queued, listOf(Formatters.distance(result.distanceKm * 1000)))) }
            }
            TrackingState.reset()
            refreshSession()
        }
    }

    fun sos(context: Context, message: String) {
        val a = assignment.value.dataOrNull
        val profile = a?.profile ?: c.session.granted?.profile ?: return
        action(null, requireOnline = false) {
            val s = c.tripSessionStore.current()
            val loc = TrackingState.state.value.lastFix?.point ?: s?.lastPoint ?: currentLocation(context)
            val busId = s?.busId ?: a?.bus?.id
            try {
                withTimeout(10_000) { c.sosRepository.raise(profile, busId, s?.tripId, loc, message) }
                emit(UiEvent.Message(R.string.sos_sent))
            } catch (_: TimeoutCancellationException) {
                // The RTDB write stays queued locally and is delivered when the connection returns.
                emit(UiEvent.Message(R.string.sos_queued))
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun currentLocation(context: Context): LatLngPoint? = try {
        withTimeoutOrNull(6_000) {
            LocationServices.getFusedLocationProviderClient(context).getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null).await()
        }?.let { LatLngPoint(it.latitude, it.longitude) }
    } catch (_: SecurityException) { null } catch (_: Exception) { null }

    private suspend fun saveCache(a: DriverAssignment) {
        runCatching {
            c.database.cacheDao().saveAssignment(
                CachedAssignmentEntity(
                    ownerUid = a.profile.uid, institutionName = a.institutionName, busId = a.bus?.id, busLabel = a.bus?.label,
                    registration = a.bus?.registrationNumber, driverName = a.bus?.driverName, driverPhone = a.bus?.driverPhone,
                    routeId = a.route?.id, routeName = a.route?.name, stopsEncoded = a.route?.stops?.let(StopCodec::encode),
                    pickupStop = a.profile.pickupStop, dropStop = a.profile.dropStop, savedAt = System.currentTimeMillis(),
                ),
            )
        }
    }

    private suspend fun loadCache(p: UserProfile, instName: String): DriverAssignment? {
        val e = runCatching { c.database.cacheDao().getAssignment(p.uid) }.getOrNull() ?: return null
        val bus = e.busId?.let { Bus(it, e.registration.orEmpty(), e.busLabel.orEmpty(), null, p.institutionId.orEmpty(), p.uid, e.driverName, e.driverPhone, e.routeId, e.routeName, "active", null, null) }
        val route = e.routeId?.let { BusRoute(it, e.routeName.orEmpty(), p.institutionId.orEmpty(), e.busId, "active", StopCodec.decode(e.stopsEncoded), null) }
        return DriverAssignment(p, e.institutionName ?: instName, bus, route, fromCache = true, cachedAt = e.savedAt)
    }

    private fun startOfToday() = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis

    init {
        // A trip interrupted by process death: reflect it and let the driver resume explicitly.
        viewModelScope.launch { refreshSession() }
    }
}

fun Fragment.driverViewModel() = activityViewModels<DriverViewModel> {
    viewModelFactory { initializer { DriverViewModel(requireContext().appContainer) } }
}
