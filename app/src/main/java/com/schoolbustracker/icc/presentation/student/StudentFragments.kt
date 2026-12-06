package com.schoolbustracker.icc.presentation.student

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.fragment.findNavController
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.MarkerOptions
import com.google.android.gms.maps.model.Polyline
import com.google.android.gms.maps.model.PolylineOptions
import com.schoolbustracker.icc.R
import com.schoolbustracker.icc.data.local.CachedAssignmentEntity
import com.schoolbustracker.icc.databinding.FragmentDetailBinding
import com.schoolbustracker.icc.databinding.FragmentMapScreenBinding
import com.schoolbustracker.icc.di.AppContainer
import com.schoolbustracker.icc.di.appContainer
import com.schoolbustracker.icc.domain.logic.Estimate
import com.schoolbustracker.icc.domain.logic.EtaCalculator
import com.schoolbustracker.icc.domain.logic.Freshness
import com.schoolbustracker.icc.domain.logic.FreshnessPolicy
import com.schoolbustracker.icc.domain.logic.GeoMath
import com.schoolbustracker.icc.domain.logic.StopCodec
import com.schoolbustracker.icc.domain.models.AccessState
import com.schoolbustracker.icc.domain.models.Bus
import com.schoolbustracker.icc.domain.models.BusLocation
import com.schoolbustracker.icc.domain.models.BusRoute
import com.schoolbustracker.icc.domain.models.LatLngPoint
import com.schoolbustracker.icc.domain.models.Role
import com.schoolbustracker.icc.domain.models.Trip
import com.schoolbustracker.icc.domain.models.UserProfile
import com.schoolbustracker.icc.maps.MapSupport
import com.schoolbustracker.icc.maps.MarkerAnimator
import com.schoolbustracker.icc.maps.toLatLng
import com.schoolbustracker.icc.notifications.DeepLink
import com.schoolbustracker.icc.presentation.common.ActionsBuilder
import com.schoolbustracker.icc.presentation.common.DetailScreen
import com.schoolbustracker.icc.presentation.common.Formatters
import com.schoolbustracker.icc.presentation.common.RoleActivity
import com.schoolbustracker.icc.presentation.common.collectWhileStarted
import com.schoolbustracker.icc.presentation.common.dial
import com.schoolbustracker.icc.utils.ErrorMessages
import com.schoolbustracker.icc.utils.UiState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

/** The student's own assignment; only the assigned bus / route / trip are ever observed. */
data class StudentView(
    val profile: UserProfile,
    val institutionName: String,
    val bus: Bus?,
    val route: BusRoute?,
    val fromCache: Boolean = false,
    val cachedAt: Long? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class StudentViewModel(private val c: AppContainer) : ViewModel() {
    private val retry = MutableStateFlow(0)
    private val granted = c.session.state.filterIsInstance<AccessState.Granted>()

    val view: StateFlow<UiState<StudentView>> = combine(retry, granted) { _, g -> g }
        .distinctUntilChanged { a, b -> a.profile == b.profile && a.institution.name == b.institution.name }
        .flatMapLatest { g ->
            val p = g.profile
            val busId = p.assignedBusId
            val source = if (busId == null) flowOf(StudentView(p, g.institution.name, null, null)) else
                c.fleetRepository.observeBus(busId)
                    // Route listener re-attaches only when the route id changes, not on every bus-document update.
                    .combineLatestByKey({ bus -> p.assignedRouteId ?: bus?.routeId }) { rid -> if (rid == null) flowOf(null) else c.fleetRepository.observeRoute(rid) }
                    .map { (bus, route) -> StudentView(p, g.institution.name, bus, route) }
            source.onEach { saveCache(it) }
                .map<StudentView, UiState<StudentView>> { UiState.Success(it) }
                .catch { e -> emit(loadCache(p, g.institution.name)?.let { UiState.Success(it) } ?: UiState.Error(e)) }
                .let { f -> flow<UiState<StudentView>> { emit(UiState.Loading); f.collect { emit(it) } } }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

    private val busKey = granted.map { it.profile.assignedBusId to it.profile.institutionId }.distinctUntilChanged()

    /** Live location of the assigned bus only (RTDB single-node read, permitted for institution members). */
    val location: StateFlow<BusLocation?> = busKey.flatMapLatest { (bus, _) ->
        if (bus == null) flowOf(null) else c.liveRepository.observeBusLocation(bus).catch { emit(null) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val activeTrip: StateFlow<Trip?> = busKey.flatMapLatest { (bus, inst) ->
        if (bus == null || inst == null) flowOf(null) else c.tripRepository.observeActiveTripForBus(inst, bus).catch { emit(null) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val livePath: StateFlow<List<LatLngPoint>> = activeTrip.map { it?.id }.distinctUntilChanged().flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else c.liveRepository.observeActiveTripPath(id).catch { emit(emptyList()) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun retry() { retry.value++ }

    fun estimate(v: StudentView, loc: BusLocation?, trip: Trip?): Estimate {
        if (trip == null) return Estimate.Unavailable("")
        val route = v.route ?: return Estimate.Unavailable("Route has no stops")
        val target = v.profile.pickupStop ?: v.profile.dropStop
        val fresh = loc?.takeIf { it.isActive && (it.tripId == null || it.tripId == trip.id) }
        return EtaCalculator.estimate(fresh?.point, fresh?.lastUpdate, fresh?.speedKmh, route.stops, target, System.currentTimeMillis())
    }

    private suspend fun saveCache(v: StudentView) {
        runCatching {
            c.database.cacheDao().saveAssignment(
                CachedAssignmentEntity(
                    v.profile.uid, v.institutionName, v.bus?.id, v.bus?.label, v.bus?.registrationNumber, v.bus?.driverName, v.bus?.driverPhone,
                    v.route?.id, v.route?.name, v.route?.stops?.let(StopCodec::encode), v.profile.pickupStop, v.profile.dropStop, System.currentTimeMillis(),
                ),
            )
        }
    }

    private suspend fun loadCache(p: UserProfile, inst: String): StudentView? {
        val e = runCatching { c.database.cacheDao().getAssignment(p.uid) }.getOrNull() ?: return null
        if (e.busId != p.assignedBusId) return null
        val bus = e.busId?.let { Bus(it, e.registration.orEmpty(), e.busLabel.orEmpty(), null, p.institutionId.orEmpty(), null, e.driverName, e.driverPhone, e.routeId, e.routeName, "active", null, null) }
        val route = e.routeId?.let { BusRoute(it, e.routeName.orEmpty(), p.institutionId.orEmpty(), e.busId, "active", StopCodec.decode(e.stopsEncoded), null) }
        return StudentView(p, e.institutionName ?: inst, bus, route, fromCache = true, cachedAt = e.savedAt)
    }
}

fun Fragment.studentViewModel() = activityViewModels<StudentViewModel> {
    viewModelFactory { initializer { StudentViewModel(requireContext().appContainer) } }
}

private fun Fragment.estimateText(e: Estimate): String = when (e) {
    is Estimate.Available -> e.etaMinutes?.let { getString(R.string.eta_distance, Formatters.distance(e.remainingMeters), it) }
        ?: getString(R.string.distance_only, Formatters.distance(e.remainingMeters))
    is Estimate.Unavailable -> if (e.reason.isBlank()) getString(R.string.estimate_unavailable) else getString(R.string.estimate_unavailable_reason, e.reason)
}

// ------------------------------------------------------------------------------------------- home

class StudentHomeFragment : Fragment() {
    private var _b: FragmentDetailBinding? = null
    private val b get() = _b!!
    private val vm by studentViewModel()
    private var map: GoogleMap? = null
    private var marker: Marker? = null
    private val animator = MarkerAnimator()
    private var mapAttached = false

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentDetailBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val screen = DetailScreen(b)
        collectWhileStarted(combine(vm.view, vm.location, vm.activeTrip) { v, l, t -> Triple(v, l, t) }) { (ui, loc, trip) ->
            when (ui) {
                UiState.Loading -> screen.state.loading()
                is UiState.Error -> screen.state.error(ErrorMessages.of(requireContext(), ui.cause), vm::retry)
                is UiState.Success -> {
                    val v = ui.data
                    if (v.profile.assignedBusId == null) {
                        screen.state.empty(getString(R.string.no_bus_student), getString(R.string.no_bus_student_message))
                        return@collectWhileStarted
                    }
                    screen.state.hide()
                    render(screen, v, loc, trip)
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            // Re-evaluate freshness ("2 min ago", stale) without new data arriving — only while visible.
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) { delay(30_000); val v = vm.view.value.dataOrNull; if (v != null && _b != null && vm.view.value is UiState.Success && v.profile.assignedBusId != null) render(screen, v, vm.location.value, vm.activeTrip.value) }
            }
        }
    }

    private fun render(s: DetailScreen, v: StudentView, loc: BusLocation?, trip: Trip?) {
        val ctx = requireContext()
        val live = trip != null && loc != null && loc.isActive
        s.header(v.profile.displayName, v.institutionName, if (trip != null) getString(R.string.trip_active) else getString(R.string.status_idle),
            Formatters.statusColor(ctx, if (trip != null) "live" else "offline"))
        s.fields(
            listOfNotNull(
                getString(R.string.label_bus) to v.bus?.label,
                getString(R.string.label_registration) to v.bus?.registrationNumber,
                getString(R.string.label_route) to v.route?.name,
                getString(R.string.label_pickup) to v.profile.pickupStop,
                getString(R.string.label_drop) to v.profile.dropStop,
                getString(R.string.label_driver) to v.bus?.driverName,
                getString(R.string.label_current_trip) to (trip?.let { getString(R.string.trip_active) + " · " + Formatters.time(ctx, it.startTime) } ?: getString(R.string.no_active_trip_student)),
                getString(R.string.label_last_location) to (if (live) Formatters.lastUpdate(ctx, loc?.lastUpdate) else getString(R.string.bus_offline_student)),
                if (trip != null) getString(R.string.label_eta) to estimateText(vm.estimate(v, loc, trip)) else null,
                if (v.fromCache) getString(R.string.label_last_sync) to getString(R.string.saved_data_note, Formatters.dateTime(ctx, v.cachedAt)) else null,
            ),
        )
        s.actions(key = listOf(v.bus?.driverPhone, v.bus?.driverName)) {
            button(getString(R.string.open_live_map), ActionsBuilder.Style.PRIMARY, R.drawable.ic_map) { findNavController().navigate(R.id.student_live) }
            v.bus?.driverPhone?.let { p -> button(getString(R.string.call) + " · " + (v.bus.driverName ?: getString(R.string.label_driver)), icon = R.drawable.ic_phone) { dial(p) } }
        }
        s.section(null, emptyList(), null)
        showMiniMap(if (live) loc else null)
    }

    private fun showMiniMap(loc: BusLocation?) {
        b.mapBox.isVisible = loc != null
        if (loc == null) return
        if (!mapAttached) { mapAttached = true; MapSupport.attach(this, b.map) { m -> map = m; m.uiSettings.setAllGesturesEnabled(false); vm.location.value?.let(::place) } }
        else place(loc)
    }

    private fun place(loc: BusLocation) {
        val m = map ?: return
        val pos = LatLng(loc.latitude, loc.longitude)
        val stale = FreshnessPolicy.of(loc.lastUpdate, System.currentTimeMillis()) != Freshness.LIVE
        val mk = marker
        if (mk == null) { marker = m.addMarker(MarkerOptions().position(pos).anchor(0.5f, 0.5f).icon(MapSupport.busIcon(requireContext(), stale))); m.moveCamera(CameraUpdateFactory.newLatLngZoom(pos, 15f)) }
        else { animator.animateTo(mk, pos); mk.setIcon(MapSupport.busIcon(requireContext(), stale)); m.animateCamera(CameraUpdateFactory.newLatLng(pos)) }
    }

    override fun onDestroyView() { animator.cancelAll(); map = null; marker = null; mapAttached = false; super.onDestroyView(); _b = null }
}

// ------------------------------------------------------------------------------------------- live bus map

class LiveBusFragment : Fragment() {
    private var _b: FragmentMapScreenBinding? = null
    private val b get() = _b!!
    private val vm by studentViewModel()
    private var map: GoogleMap? = null
    private var busMarker: Marker? = null
    private var pathLine: Polyline? = null
    private val animator = MarkerAnimator()
    private var drawnRoute: Pair<BusRoute?, String?>? = null
    private var follow = true

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentMapScreenBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        MapSupport.attach(this, b.map) { m ->
            map = m
            m.setOnCameraMoveStartedListener { if (it == GoogleMap.OnCameraMoveStartedListener.REASON_GESTURE) follow = false }
            redraw(fit = true)
        }
        b.recenter.setOnClickListener { follow = true; redraw(fit = true) }
        collectWhileStarted(combine(vm.view, vm.location, vm.activeTrip, vm.livePath) { v, l, t, p -> listOf(v, l, t, p) }) { redraw() }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) { while (isActive) { delay(30_000); if (_b != null) renderPanel() } }
        }
    }

    private fun redraw(fit: Boolean = false) {
        renderPanel()
        val m = map ?: return
        val v = vm.view.value.dataOrNull ?: return
        val target = v.profile.pickupStop
        if (drawnRoute != (v.route to target)) {
            drawnRoute = v.route to target
            m.clear(); busMarker = null; pathLine = null
            val stops = v.route?.stops?.sortedBy { it.order }?.filter { GeoMath.isValid(it.latitude, it.longitude) }.orEmpty()
            if (stops.size >= 2) m.addPolyline(PolylineOptions().addAll(stops.map { it.point.toLatLng() }).width(10f).color(requireContext().getColor(R.color.sbt_text_secondary)))
            stops.forEachIndexed { i, s ->
                val mine = s.name.equals(v.profile.pickupStop, true) || s.name.equals(v.profile.dropStop, true)
                m.addMarker(MarkerOptions().position(s.point.toLatLng()).title("${i + 1}. ${s.name}").icon(MapSupport.stopIcon(requireContext(), mine)).zIndex(if (mine) 1f else 0f))
            }
            if (stops.isNotEmpty() && vm.location.value == null) MapSupport.fit(m, stops.map { it.point.toLatLng() }, 100)
        }
        val trip = vm.activeTrip.value
        val path = if (trip != null) vm.livePath.value.map { it.toLatLng() } else emptyList()
        if (path.size >= 2) {
            if (pathLine == null) pathLine = m.addPolyline(PolylineOptions().width(10f).color(requireContext().getColor(R.color.sbt_primary)).zIndex(0.5f))
            pathLine?.points = path
        } else { pathLine?.remove(); pathLine = null }
        val loc = vm.location.value?.takeIf { it.isActive || trip != null }
        if (loc == null) { busMarker?.remove(); busMarker = null; return }
        val pos = LatLng(loc.latitude, loc.longitude)
        val stale = FreshnessPolicy.of(loc.lastUpdate, System.currentTimeMillis()) != Freshness.LIVE
        val mk = busMarker
        if (mk == null) {
            busMarker = m.addMarker(MarkerOptions().position(pos).anchor(0.5f, 0.5f).zIndex(2f).title(v.bus?.label).icon(MapSupport.busIcon(requireContext(), stale)))
            m.moveCamera(CameraUpdateFactory.newLatLngZoom(pos, 15f))
        } else { animator.animateTo(mk, pos); mk.setIcon(MapSupport.busIcon(requireContext(), stale)) }
        if (fit) {
            val pickup = v.route?.stops?.firstOrNull { it.name.equals(target, true) }?.point?.toLatLng()
            MapSupport.fit(m, listOfNotNull(pos, pickup), 140)
        } else if (follow) m.animateCamera(CameraUpdateFactory.newLatLng(pos))
    }

    private fun renderPanel() {
        val ctx = context ?: return
        val ui = vm.view.value
        b.panelActions.removeAllViews()
        val v = ui.dataOrNull
        if (v == null) {
            b.panelTitle.text = getString(R.string.nav_live_bus)
            b.panelStatus.isVisible = false
            b.panelLine1.text = (ui as? UiState.Error)?.let { ErrorMessages.of(ctx, it.cause) } ?: getString(R.string.loading)
            b.panelLine2.text = null; b.panelLine3.text = null
            if (ui is UiState.Error) ActionsBuilder(b.panelActions).button(getString(R.string.retry)) { vm.retry() }
            return
        }
        if (v.profile.assignedBusId == null) {
            b.panelTitle.text = getString(R.string.no_bus_student)
            b.panelStatus.isVisible = false
            b.panelLine1.text = getString(R.string.no_bus_student_message)
            b.panelLine2.text = null; b.panelLine3.text = null
            return
        }
        val trip = vm.activeTrip.value
        val loc = vm.location.value
        b.panelTitle.text = listOfNotNull(v.bus?.label, v.bus?.registrationNumber?.ifBlank { null }).joinToString(" · ")
        b.panelStatus.isVisible = true
        b.panelStatus.text = if (trip != null) getString(R.string.trip_active) else getString(R.string.no_active_trip)
        b.panelStatus.setTextColor(Formatters.statusColor(ctx, if (trip != null) "live" else "offline"))
        b.panelLine1.text = listOfNotNull(v.bus?.driverName?.let { getString(R.string.label_driver) + ": " + it }, v.route?.name).joinToString(" · ")
        b.panelLine2.text = if (trip == null) getString(R.string.no_active_trip_student) else estimateText(vm.estimate(v, loc, trip))
        b.panelLine3.text = listOfNotNull(
            if (loc != null && (loc.isActive || trip != null)) Formatters.lastUpdate(ctx, loc.lastUpdate) else getString(R.string.bus_offline_student),
            loc?.speedKmh?.takeIf { trip != null && FreshnessPolicy.of(loc.lastUpdate, System.currentTimeMillis()) == Freshness.LIVE }
                ?.let { getString(R.string.speed_x, String.format(Locale.getDefault(), "%.0f", it)) },
        ).joinToString(" · ")
        v.bus?.driverPhone?.let { p -> ActionsBuilder(b.panelActions).button(getString(R.string.call), icon = R.drawable.ic_phone) { dial(p) } }
    }

    override fun onDestroyView() { animator.cancelAll(); map = null; busMarker = null; pathLine = null; drawnRoute = null; super.onDestroyView(); _b = null }
}

// ------------------------------------------------------------------------------------------- activity

class StudentActivity : RoleActivity() {
    override val role = Role.STUDENT
    override val graph = R.navigation.nav_student
    override val menu = R.menu.menu_student
    override val topLevel = setOf(R.id.student_home, R.id.student_live, R.id.trips, R.id.notifications, R.id.profile)

    override fun handleDeepLink(extras: Bundle) {
        when (DeepLink.targetFor(extras.getString(DeepLink.KEY_TYPE))) {
            DeepLink.Target.TRIP -> {
                val type = extras.getString(DeepLink.KEY_TYPE)
                if (type == "trip_completed") extras.getString(DeepLink.KEY_TRIP_ID)?.let { open(R.id.trip_detail, bundleOf("tripId" to it)) } ?: open(R.id.trips)
                else open(R.id.student_live)
            }
            DeepLink.Target.HOME -> open(R.id.student_home)
            DeepLink.Target.NOTIFICATIONS, DeepLink.Target.SOS, DeepLink.Target.REGISTRATIONS -> open(R.id.notifications)
            null -> Unit
        }
    }
}
