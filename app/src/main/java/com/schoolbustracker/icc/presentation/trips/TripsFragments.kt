package com.schoolbustracker.icc.presentation.trips

import com.schoolbustracker.icc.presentation.common.screenTitle
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.fragment.findNavController
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.MarkerOptions
import com.google.android.gms.maps.model.Polyline
import com.google.android.gms.maps.model.PolylineOptions
import com.google.android.material.chip.Chip
import com.google.android.material.datepicker.MaterialDatePicker
import com.schoolbustracker.icc.R
import com.schoolbustracker.icc.data.local.CachedTripEntity
import com.schoolbustracker.icc.databinding.FragmentDetailBinding
import com.schoolbustracker.icc.databinding.FragmentListBinding
import com.schoolbustracker.icc.di.AppContainer
import com.schoolbustracker.icc.domain.logic.FreshnessPolicy
import com.schoolbustracker.icc.domain.models.AccessState
import com.schoolbustracker.icc.domain.models.BusLocation
import com.schoolbustracker.icc.domain.models.LatLngPoint
import com.schoolbustracker.icc.domain.models.Trip
import com.schoolbustracker.icc.domain.models.TripStatus
import com.schoolbustracker.icc.maps.MapSupport
import com.schoolbustracker.icc.maps.MarkerAnimator
import com.schoolbustracker.icc.maps.toLatLng
import com.schoolbustracker.icc.presentation.common.DetailScreen
import com.schoolbustracker.icc.presentation.common.Formatters
import com.schoolbustracker.icc.presentation.common.ListScreen
import com.schoolbustracker.icc.presentation.common.Row
import com.schoolbustracker.icc.presentation.common.appViewModels
import com.schoolbustracker.icc.presentation.common.collectWhileStarted
import com.schoolbustracker.icc.presentation.common.container
import com.schoolbustracker.icc.presentation.common.pickOne
import com.schoolbustracker.icc.utils.ErrorMessages
import com.schoolbustracker.icc.utils.UiState
import com.schoolbustracker.icc.utils.asUiState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.TimeZone

object TripArgs {
    const val MODE = "mode"
    const val BUS_ID = "busId"
    const val DRIVER_ID = "driverId"
    const val TITLE = "title"
    const val TRIP_ID = "tripId"

    const val MODE_DEPARTMENT = "department"
    const val MODE_MINE_DRIVER = "driver"
    const val MODE_MINE_STUDENT = "student"
    const val MODE_BUS = "bus"
    const val MODE_DRIVER_UID = "driver_uid"

    fun forBus(busId: String, title: String) = bundleOf(MODE to MODE_BUS, BUS_ID to busId, TITLE to title)
    fun forDriver(driverId: String, title: String) = bundleOf(MODE to MODE_DRIVER_UID, DRIVER_ID to driverId, TITLE to title)
    fun detail(tripId: String) = bundleOf(TRIP_ID to tripId)
}

data class TripFilters(val status: TripStatus = TripStatus.ACTIVE, val dayStart: Long? = null, val busId: String? = null, val driverId: String? = null)

/** The trips of one scope; department mode is filtered by status chips + date / bus / driver. */
@OptIn(ExperimentalCoroutinesApi::class)
class TripsViewModel(private val c: AppContainer, private val mode: String, private val busArg: String?, private val driverArg: String?) : ViewModel() {
    val filters = MutableStateFlow(TripFilters())
    private val retry = MutableStateFlow(0)
    private val granted = c.session.state.filterIsInstance<AccessState.Granted>()

    /** All trips of the scope (before date/bus/driver filters), with an "offline cache" flag. */
    private val source: Flow<UiState<Pair<List<Trip>, Boolean>>> = combine(retry, granted.map { it.profile }.distinctUntilChanged { a, b ->
        a.uid == b.uid && a.institutionId == b.institutionId && a.assignedBusId == b.assignedBusId
    }, filters.map { it.status }.distinctUntilChanged()) { _, p, st -> Triple(p, st, Unit) }
        .flatMapLatest { (p, status, _) ->
            val inst = p.institutionId ?: return@flatMapLatest flowOf<UiState<Pair<List<Trip>, Boolean>>>(UiState.Success(emptyList<Trip>() to false))
            val live: Flow<List<Trip>> = when (mode) {
                TripArgs.MODE_DEPARTMENT -> c.tripRepository.observeTripsByStatus(inst, status)
                TripArgs.MODE_MINE_DRIVER -> c.tripRepository.observeTripsForDriver(inst, p.uid)
                TripArgs.MODE_MINE_STUDENT -> p.assignedBusId?.let { c.tripRepository.observeTripsForBus(inst, it) } ?: flowOf(emptyList())
                TripArgs.MODE_BUS -> busArg?.let { c.tripRepository.observeTripsForBus(inst, it) } ?: flowOf(emptyList())
                TripArgs.MODE_DRIVER_UID -> driverArg?.let { c.tripRepository.observeTripsForDriver(inst, it) } ?: flowOf(emptyList())
                else -> emptyFlow()
            }
            val cacheable = mode == TripArgs.MODE_MINE_DRIVER || mode == TripArgs.MODE_MINE_STUDENT
            live.onEach { list -> if (cacheable) saveCache(p.uid, list) }
                .map<List<Trip>, UiState<Pair<List<Trip>, Boolean>>> { UiState.Success(it to false) }
                .catch { e ->
                    val cached = if (cacheable) c.database.cacheDao().getTrips(p.uid).map(::fromCache) else emptyList()
                    emit(if (cached.isNotEmpty()) UiState.Success(cached to true) else UiState.Error(e))
                }
                .let { f -> flow<UiState<Pair<List<Trip>, Boolean>>> { emit(UiState.Loading); f.collect { emit(it) } } }
        }.shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), replay = 1)

    val state: StateFlow<UiState<Pair<List<Trip>, Boolean>>> = combine(source, filters) { ui, f ->
        when (ui) {
            is UiState.Success -> UiState.Success(applyFilters(ui.data.first, f) to ui.data.second)
            else -> ui
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

    /** Distinct buses / drivers seen in the loaded trips, for the filter pickers. */
    val options: StateFlow<Pair<List<Pair<String, String>>, List<Pair<String, String>>>> = source.map { ui ->
        val list = ui.dataOrNull?.first.orEmpty()
        list.map { it.busId to (it.busNumber ?: it.busId) }.distinct().sortedBy { it.second } to
            list.mapNotNull { t -> t.driverId?.let { it to (t.driverName ?: it) } }.distinct().sortedBy { it.second }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList<Pair<String, String>>() to emptyList())

    fun retry() { retry.value++ }

    private fun applyFilters(list: List<Trip>, f: TripFilters) = list.filter { t ->
        (mode != TripArgs.MODE_DEPARTMENT || t.status == f.status) &&
            (f.busId == null || t.busId == f.busId) &&
            (f.driverId == null || t.driverId == f.driverId) &&
            (f.dayStart == null || (t.startTime != null && t.startTime >= f.dayStart && t.startTime < f.dayStart + DAY_MS))
    }

    private suspend fun saveCache(uid: String, list: List<Trip>) {
        runCatching {
            c.database.cacheDao().replaceTrips(uid, list.take(50).map {
                CachedTripEntity(uid, it.id, it.busNumber, it.routeName, it.driverName, it.status.stored, it.startTime, it.endTime, it.distanceKm)
            })
        }
    }

    private fun fromCache(e: CachedTripEntity) = Trip(
        id = e.id, institutionId = "", busId = "", busNumber = e.busLabel, driverId = null, driverName = e.driverName, routeId = null,
        routeName = e.routeName, status = TripStatus.fromStored(e.status), startTime = e.startTime, endTime = e.endTime, startLocation = null,
        endLocation = null, lastLocationUpdate = null, distanceKm = e.distanceKm, tripType = null, path = emptyList(),
    )

    companion object { const val DAY_MS = 24 * 60 * 60 * 1000L }
}

class TripsFragment : Fragment() {
    private var _b: FragmentListBinding? = null
    private val b get() = _b!!
    private val mode get() = arguments?.getString(TripArgs.MODE) ?: defaultMode()
    private val vm by appViewModels { TripsViewModel(it, mode, arguments?.getString(TripArgs.BUS_ID), arguments?.getString(TripArgs.DRIVER_ID)) }

    private fun defaultMode() = when (container.session.granted?.role) {
        com.schoolbustracker.icc.domain.models.Role.DRIVER -> TripArgs.MODE_MINE_DRIVER
        com.schoolbustracker.icc.domain.models.Role.STUDENT -> TripArgs.MODE_MINE_STUDENT
        else -> TripArgs.MODE_DEPARTMENT
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentListBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        arguments?.getString(TripArgs.TITLE)?.let { screenTitle(it) }
        val screen = ListScreen(b) { row -> findNavController().navigate(R.id.trip_detail, TripArgs.detail(row.id)) }
        if (mode == TripArgs.MODE_DEPARTMENT) {
            val statuses = listOf(TripStatus.ACTIVE, TripStatus.COMPLETED, TripStatus.CANCELLED)
            screen.chips(statuses.map { Formatters.tripStatus(requireContext(), it) }, statuses.indexOf(vm.filters.value.status)) { i ->
                vm.filters.value = vm.filters.value.copy(status = statuses[i])
            }
            b.filtersScroll.isVisible = true
            collectWhileStarted(combine(vm.filters, vm.options) { f, _ -> f }) { renderFilterChips(it) }
        }
        collectWhileStarted(vm.state) { ui ->
            val rows: UiState<List<Row>> = when (ui) {
                is UiState.Success -> UiState.Success(ui.data.first.map(::row))
                is UiState.Error -> ui
                UiState.Loading -> UiState.Loading
            }
            val data = ui.dataOrNull
            screen.summary(
                when {
                    data == null -> null
                    data.second -> getString(R.string.notifications_cached)
                    data.first.isNotEmpty() -> getString(R.string.trips_count, data.first.size)
                    else -> null
                },
            )
            val filtered = vm.filters.value.let { it.dayStart != null || it.busId != null || it.driverId != null }
            screen.render(rows, getString(if (filtered) R.string.no_trips_filter else R.string.no_trips), null, vm::retry)
        }
    }

    private fun renderFilterChips(f: TripFilters) {
        val (buses, drivers) = vm.options.value
        b.filters.removeAllViews()
        fun chip(text: String, active: Boolean, onClick: () -> Unit) {
            b.filters.addView(Chip(requireContext()).apply {
                this.text = text
                isCheckable = false
                isCloseIconVisible = active
                chipIcon = null
                setOnClickListener { onClick() }
                setOnCloseIconClickListener { onClick() }
                layoutParams = ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = 16 }
            })
        }
        chip(f.dayStart?.let { Formatters.dateTime(requireContext(), it).substringBefore(",") } ?: getString(R.string.any_date), f.dayStart != null) {
            if (f.dayStart != null) vm.filters.value = f.copy(dayStart = null) else pickDate()
        }
        chip(buses.firstOrNull { it.first == f.busId }?.second ?: getString(R.string.any_bus), f.busId != null) {
            if (f.busId != null) vm.filters.value = f.copy(busId = null)
            else if (buses.isNotEmpty()) requireContext().pickOne(getString(R.string.label_bus), buses.map { it.second }) { vm.filters.value = vm.filters.value.copy(busId = buses[it].first) }
        }
        chip(drivers.firstOrNull { it.first == f.driverId }?.second ?: getString(R.string.any_driver), f.driverId != null) {
            if (f.driverId != null) vm.filters.value = f.copy(driverId = null)
            else if (drivers.isNotEmpty()) requireContext().pickOne(getString(R.string.label_driver), drivers.map { it.second }) { vm.filters.value = vm.filters.value.copy(driverId = drivers[it].first) }
        }
    }

    private fun pickDate() {
        val picker = MaterialDatePicker.Builder.datePicker().setTitleText(R.string.filter).build()
        picker.addOnPositiveButtonClickListener { utcMs ->
            // The picker returns UTC midnight; convert to the local day's start.
            val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = utcMs }
            val local = Calendar.getInstance().apply {
                clear(); set(utc.get(Calendar.YEAR), utc.get(Calendar.MONTH), utc.get(Calendar.DAY_OF_MONTH), 0, 0, 0)
            }
            vm.filters.value = vm.filters.value.copy(dayStart = local.timeInMillis)
        }
        picker.show(childFragmentManager, "date")
    }

    private fun row(t: Trip): Row {
        val ctx = requireContext()
        val sub = listOfNotNull(
            Formatters.dateTime(ctx, t.startTime),
            if (t.status == TripStatus.ACTIVE) null else Formatters.duration(ctx, t.startTime, t.endTime),
            t.distanceKm?.takeIf { it > 0 }?.let { Formatters.distance(it * 1000) },
        ).joinToString(" · ")
        return Row(
            id = t.id,
            title = listOfNotNull(t.busNumber ?: t.busId.ifBlank { null }, t.routeName).joinToString(" · ").ifBlank { t.id },
            subtitle = sub,
            meta = t.driverName,
            status = Formatters.tripStatus(ctx, t.status),
            statusColor = Formatters.statusColor(ctx, t.status.stored),
            icon = R.drawable.ic_route,
            clickable = t.institutionId.isNotBlank(),
        )
    }

    override fun onDestroyView() { super.onDestroyView(); _b = null }
}

// ------------------------------------------------------------------------------------------- trip detail

@OptIn(ExperimentalCoroutinesApi::class)
class TripDetailViewModel(c: AppContainer, tripId: String) : ViewModel() {
    private val retry = MutableStateFlow(0)
    val trip: StateFlow<UiState<Trip?>> = retry.flatMapLatest { c.tripRepository.observeTrip(tripId).asUiState() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

    /** Live path + bus location, only while the trip is active. */
    val livePath: StateFlow<List<LatLngPoint>> = trip.map { (it.dataOrNull)?.takeIf { t -> t.status == TripStatus.ACTIVE }?.id }
        .distinctUntilChanged()
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else c.liveRepository.observeActiveTripPath(id).catch { emit(emptyList()) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val liveBus: StateFlow<BusLocation?> = trip.map { (it.dataOrNull)?.takeIf { t -> t.status == TripStatus.ACTIVE }?.busId }
        .distinctUntilChanged()
        .flatMapLatest { id -> if (id.isNullOrBlank()) flowOf(null) else c.liveRepository.observeBusLocation(id).catch { emit(null) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun retry() { retry.value++ }
}

class TripDetailFragment : Fragment() {
    private var _b: FragmentDetailBinding? = null
    private val b get() = _b!!
    private val tripId get() = requireArguments().getString(TripArgs.TRIP_ID).orEmpty()
    private val vm by appViewModels { TripDetailViewModel(it, tripId) }
    private var map: GoogleMap? = null
    private var pathLine: Polyline? = null
    private var busMarker: Marker? = null
    private val animator = MarkerAnimator()
    private var fitted = false
    private var endpoints = mutableListOf<Marker>()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentDetailBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val screen = DetailScreen(b)
        b.mapBox.isVisible = true
        MapSupport.attach(this, b.map) { m -> map = m; vm.trip.value.dataOrNull?.let(::drawStatic); drawLive() }
        collectWhileStarted(vm.trip) { ui ->
            when (ui) {
                UiState.Loading -> screen.state.loading()
                is UiState.Error -> screen.state.error(ErrorMessages.of(requireContext(), ui.cause), vm::retry)
                is UiState.Success -> {
                    val t = ui.data
                    if (t == null) { screen.state.empty(getString(R.string.error_not_found)); return@collectWhileStarted }
                    screen.state.hide()
                    render(screen, t)
                    drawStatic(t)
                }
            }
        }
        collectWhileStarted(vm.livePath) { drawLive() }
        collectWhileStarted(vm.liveBus) { drawLive() }
    }

    private fun render(s: DetailScreen, t: Trip) {
        val ctx = requireContext()
        s.header(listOfNotNull(t.busNumber, t.routeName).joinToString(" · ").ifBlank { getString(R.string.trip_details) },
            t.driverName, Formatters.tripStatus(ctx, t.status), Formatters.statusColor(ctx, t.status.stored))
        s.fields(
            listOf(
                getString(R.string.label_bus) to t.busNumber,
                getString(R.string.label_route) to t.routeName,
                getString(R.string.label_driver) to t.driverName,
                getString(R.string.trip_type) to Formatters.statusLabel(t.tripType),
                getString(R.string.started) to Formatters.dateTime(ctx, t.startTime),
                getString(R.string.ended) to if (t.status == TripStatus.ACTIVE) getString(R.string.trip_active) else Formatters.dateTime(ctx, t.endTime),
                getString(R.string.duration) to if (t.status == TripStatus.ACTIVE) Formatters.duration(ctx, t.startTime, System.currentTimeMillis()) else Formatters.duration(ctx, t.startTime, t.endTime),
                getString(R.string.distance) to t.distanceKm?.takeIf { it > 0 }?.let { Formatters.distance(it * 1000) },
                getString(R.string.label_last_location) to Formatters.lastUpdate(ctx, t.lastLocationUpdate),
            ),
        )
        s.actions { }
        val noPath = t.status != TripStatus.ACTIVE && t.path.size < 2 && t.startLocation == null
        s.section(null, emptyList(), if (noPath) getString(R.string.trip_path_unavailable) else null)
    }

    private fun drawStatic(t: Trip) {
        val m = map ?: return
        if (t.status == TripStatus.ACTIVE) return
        endpoints.forEach { it.remove() }; endpoints.clear()
        val pts = t.path.map { it.toLatLng() }
        pathLine?.remove()
        if (pts.size >= 2) pathLine = m.addPolyline(PolylineOptions().addAll(pts).width(10f).color(requireContext().getColor(R.color.sbt_primary)))
        (t.startLocation ?: t.path.firstOrNull())?.let { endpoints += m.addMarker(MarkerOptions().position(it.toLatLng()).title(getString(R.string.started)).icon(MapSupport.stopIcon(requireContext(), false)))!! }
        (t.endLocation ?: t.path.lastOrNull())?.let { endpoints += m.addMarker(MarkerOptions().position(it.toLatLng()).title(getString(R.string.ended)).icon(MapSupport.stopIcon(requireContext(), true)))!! }
        if (!fitted) {
            val all = pts + listOfNotNull(t.startLocation?.toLatLng(), t.endLocation?.toLatLng())
            if (all.isNotEmpty()) { MapSupport.fit(m, all, 80); fitted = true }
        }
    }

    private fun drawLive() {
        val m = map ?: return
        val t = vm.trip.value.dataOrNull ?: return
        if (t.status != TripStatus.ACTIVE) return
        val pts = vm.livePath.value.map { it.toLatLng() }
        if (pts.size >= 2) {
            if (pathLine == null) pathLine = m.addPolyline(PolylineOptions().width(10f).color(requireContext().getColor(R.color.sbt_primary)))
            pathLine?.points = pts
        }
        val loc = vm.liveBus.value?.takeIf { it.tripId == null || it.tripId == t.id }
        if (loc != null) {
            val stale = FreshnessPolicy.of(loc.lastUpdate, System.currentTimeMillis()) != com.schoolbustracker.icc.domain.logic.Freshness.LIVE
            val pos = LatLng(loc.latitude, loc.longitude)
            val marker = busMarker
            if (marker == null) busMarker = m.addMarker(MarkerOptions().position(pos).anchor(0.5f, 0.5f).icon(MapSupport.busIcon(requireContext(), stale)).title(t.busNumber))
            else { animator.animateTo(marker, pos); marker.setIcon(MapSupport.busIcon(requireContext(), stale)) }
        }
        if (!fitted) {
            val all = pts + listOfNotNull(loc?.let { LatLng(it.latitude, it.longitude) })
            if (all.isNotEmpty()) { MapSupport.fit(m, all, 80); fitted = true }
        }
    }

    override fun onDestroyView() {
        animator.cancelAll(); map = null; pathLine = null; busMarker = null; endpoints.clear(); fitted = false
        super.onDestroyView(); _b = null
    }
}
