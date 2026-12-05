package com.schoolbustracker.icc.presentation.department

import com.schoolbustracker.icc.presentation.common.screenTitle
import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.setFragmentResult
import androidx.fragment.app.setFragmentResultListener
import androidx.lifecycle.ViewModel
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.MarkerOptions
import com.google.android.gms.maps.model.PolylineOptions
import com.schoolbustracker.icc.R
import com.schoolbustracker.icc.databinding.FragmentBusEditBinding
import com.schoolbustracker.icc.databinding.FragmentDetailBinding
import com.schoolbustracker.icc.databinding.FragmentListBinding
import com.schoolbustracker.icc.databinding.FragmentRouteEditBinding
import com.schoolbustracker.icc.databinding.FragmentStopPickerBinding
import com.schoolbustracker.icc.databinding.ItemStopEditBinding
import com.schoolbustracker.icc.di.AppContainer
import com.schoolbustracker.icc.domain.logic.Freshness
import com.schoolbustracker.icc.domain.logic.FreshnessPolicy
import com.schoolbustracker.icc.domain.logic.GeoMath
import com.schoolbustracker.icc.domain.logic.Validators
import com.schoolbustracker.icc.domain.models.Bus
import com.schoolbustracker.icc.domain.models.BusLocation
import com.schoolbustracker.icc.domain.models.BusRoute
import com.schoolbustracker.icc.domain.models.Stop
import com.schoolbustracker.icc.domain.models.UserProfile
import com.schoolbustracker.icc.domain.repositories.BusInput
import com.schoolbustracker.icc.maps.MapSupport
import com.schoolbustracker.icc.maps.MarkerAnimator
import com.schoolbustracker.icc.maps.toLatLng
import com.schoolbustracker.icc.presentation.common.ActionViewModel
import com.schoolbustracker.icc.presentation.common.ActionsBuilder
import com.schoolbustracker.icc.presentation.common.DetailScreen
import com.schoolbustracker.icc.presentation.common.Formatters
import com.schoolbustracker.icc.presentation.common.ListScreen
import com.schoolbustracker.icc.presentation.common.Row
import com.schoolbustracker.icc.presentation.common.appViewModels
import com.schoolbustracker.icc.presentation.common.bindEvents
import com.schoolbustracker.icc.presentation.common.collectWhileStarted
import com.schoolbustracker.icc.presentation.common.confirm
import com.schoolbustracker.icc.presentation.common.dial
import com.schoolbustracker.icc.presentation.common.pickOne
import com.schoolbustracker.icc.presentation.common.snack
import com.schoolbustracker.icc.presentation.trips.TripArgs
import com.schoolbustracker.icc.utils.ErrorMessages
import com.schoolbustracker.icc.utils.UiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import java.util.Locale

const val ARG_BUS_ID = "busId"
const val ARG_ROUTE_ID = "routeId"
private val BUS_STATUSES = listOf("active", "inactive", "maintenance")
private val ROUTE_STATUSES = listOf("active", "inactive")

class FleetActionsViewModel(c: AppContainer) : ActionViewModel(c) {
    private val inst get() = c.session.granted?.profile?.institutionId.orEmpty()

    fun saveBus(busId: String?, input: BusInput) = action(R.string.bus_saved, finish = true) { c.fleetRepository.saveBus(inst, busId, input) }
    fun setBusStatus(bus: Bus, status: String) = action(R.string.status_updated) { c.fleetRepository.setBusStatus(bus.id, status) }
    fun deleteBus(bus: Bus) = action(R.string.bus_deleted, finish = true) {
        if (c.tripRepository.findActiveTripForBus(inst, bus.id) != null) throw IllegalStateException(c.appContext.getString(R.string.bus_active_trip_block))
        c.fleetRepository.deleteBus(bus)
    }
    fun assignDriver(bus: Bus, driver: UserProfile?, all: List<Bus>) =
        action(if (driver == null) R.string.driver_unassigned else R.string.driver_assigned) { c.fleetRepository.assignDriver(inst, bus, driver, all) }
    fun assignRoute(bus: Bus, route: BusRoute?, all: List<BusRoute>) = action(R.string.route_assigned) { c.fleetRepository.assignRoute(bus, route, all) }
    fun saveRoute(routeId: String?, name: String, status: String, stops: List<Stop>) =
        action(R.string.route_saved, finish = true) { c.fleetRepository.saveRoute(inst, routeId, name, status, stops) }
    fun deleteRoute(route: BusRoute) = action(R.string.route_deleted, finish = true) { c.fleetRepository.deleteRoute(route) }
}

private fun Fragment.statusText(s: String) = getString(
    when (s) { "active" -> R.string.status_active; "inactive" -> R.string.status_inactive; "maintenance" -> R.string.status_maintenance; else -> R.string.unknown },
)

// ------------------------------------------------------------------------------------------- buses

class BusesFragment : Fragment() {
    private var _b: FragmentListBinding? = null
    private val b get() = _b!!
    private val data by departmentData()
    private val query = MutableStateFlow("")
    private val filter = MutableStateFlow(0)

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentListBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val screen = ListScreen(b) { findNavController().navigate(R.id.bus_detail, bundleOf(ARG_BUS_ID to it.id)) }
        screen.search(getString(R.string.search_buses_hint)) { query.value = it }
        screen.chips(listOf(getString(R.string.all)) + BUS_STATUSES.map { statusText(it) }, filter.value) { filter.value = it }
        screen.fab(getString(R.string.add_bus)) { findNavController().navigate(R.id.bus_edit) }
        collectWhileStarted(combine(data.buses, data.busLocations, query, filter) { bu, l, q, f -> Quad(bu, l, q, f) }) { (ui, locUi, q, f) ->
            val locs = locUi.dataOrNull.orEmpty()
            val now = System.currentTimeMillis()
            val rows: UiState<List<Row>> = when (ui) {
                is UiState.Success -> UiState.Success(ui.data.filter { bus ->
                    (f == 0 || bus.status == BUS_STATUSES[f - 1]) &&
                        (q.isBlank() || listOfNotNull(bus.busNumber, bus.registrationNumber, bus.driverName, bus.routeName).any { it.contains(q.trim(), true) })
                }.map { bus ->
                    val live = Dept.busLive(locs[bus.id], now)
                    Row(
                        id = bus.id, title = bus.label,
                        subtitle = listOfNotNull(bus.registrationNumber.ifBlank { null }, bus.routeName).joinToString(" · "),
                        meta = bus.driverName ?: "${getString(R.string.label_driver)}: ${getString(R.string.not_assigned)}",
                        status = if (live) getString(R.string.label_online) else statusText(bus.status),
                        statusColor = Formatters.statusColor(requireContext(), if (live) "live" else bus.status),
                        icon = R.drawable.ic_bus,
                    )
                })
                is UiState.Error -> ui
                UiState.Loading -> UiState.Loading
            }
            screen.render(rows, getString(R.string.no_buses), getString(R.string.no_buses_message), data::retry, getString(R.string.add_bus) to { findNavController().navigate(R.id.bus_edit) })
        }
    }

    override fun onDestroyView() { super.onDestroyView(); _b = null }
}

class BusDetailFragment : Fragment() {
    private var _b: FragmentDetailBinding? = null
    private val b get() = _b!!
    private val data by departmentData()
    private val actions by appViewModels { FleetActionsViewModel(it) }
    private val busId get() = requireArguments().getString(ARG_BUS_ID).orEmpty()
    private var map: GoogleMap? = null
    private var marker: Marker? = null
    private val animator = MarkerAnimator()
    private var lastLoc: BusLocation? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentDetailBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val screen = DetailScreen(b)
        bindEvents(actions)
        val support = combine(data.drivers, data.routes, data.activeTrips) { d, r, t -> Triple(d.dataOrNull.orEmpty(), r.dataOrNull.orEmpty(), t.dataOrNull.orEmpty()) }
        collectWhileStarted(combine(data.buses, data.busLocations, support, actions.busy) { bu, l, s, busy -> Quad(bu, l, s, busy) }) { (ui, locUi, sup, busy) ->
            when (ui) {
                UiState.Loading -> screen.state.loading()
                is UiState.Error -> screen.state.error(ErrorMessages.of(requireContext(), ui.cause), data::retry)
                is UiState.Success -> {
                    val bus = ui.data.firstOrNull { it.id == busId }
                    if (bus == null) { if (!busy) screen.state.empty(getString(R.string.error_not_found)); return@collectWhileStarted }
                    screen.state.hide()
                    val loc = locUi.dataOrNull?.get(bus.id)
                    render(screen, bus, ui.data, loc, sup.first, sup.second, sup.third.firstOrNull { it.busId == bus.id }, busy)
                    showLocation(loc)
                }
            }
        }
    }

    private fun render(s: DetailScreen, bus: Bus, all: List<Bus>, loc: BusLocation?, drivers: List<UserProfile>, routes: List<BusRoute>, trip: com.schoolbustracker.icc.domain.models.Trip?, busy: Boolean) {
        val ctx = requireContext()
        s.header(bus.label, bus.registrationNumber, statusText(bus.status), Formatters.statusColor(ctx, bus.status))
        s.fields(
            listOf(
                getString(R.string.label_registration) to bus.registrationNumber,
                getString(R.string.label_capacity) to bus.capacity?.toString(),
                getString(R.string.label_vehicle_model).substringBefore(" (") to bus.vehicleModel,
                getString(R.string.label_driver) to (bus.driverName ?: getString(R.string.not_assigned)),
                getString(R.string.label_driver_phone) to bus.driverPhone,
                getString(R.string.label_route) to (bus.routeName ?: getString(R.string.not_assigned)),
                getString(R.string.label_current_trip) to (trip?.let { getString(R.string.trip_active) + " · " + Formatters.dateTime(ctx, it.startTime) } ?: getString(R.string.no_active_trip)),
                getString(R.string.current_location) to (loc?.let { Formatters.lastUpdate(ctx, it.lastUpdate) } ?: getString(R.string.no_location_yet)),
                getString(R.string.label_speed) to loc?.speedKmh?.takeIf { FreshnessPolicy.of(loc.lastUpdate, System.currentTimeMillis()) == Freshness.LIVE }
                    ?.let { getString(R.string.speed_x, String.format(Locale.getDefault(), "%.0f", it)) },
            ),
        )
        s.actions {
            button(getString(R.string.edit_bus), ActionsBuilder.Style.PRIMARY, R.drawable.ic_edit, enabled = !busy) { findNavController().navigate(R.id.bus_edit, bundleOf(ARG_BUS_ID to bus.id)) }
            button(getString(R.string.assign_driver), icon = R.drawable.ic_person, enabled = !busy) { chooseDriver(bus, all, drivers) }
            button(getString(R.string.assign_route), icon = R.drawable.ic_route, enabled = !busy) { chooseRoute(bus, routes) }
            button(getString(R.string.change_status), icon = R.drawable.ic_refresh, enabled = !busy) {
                requireContext().pickOne(getString(R.string.change_status), BUS_STATUSES.map { statusText(it) }, BUS_STATUSES.indexOf(bus.status)) { i ->
                    if (BUS_STATUSES[i] != bus.status) actions.setBusStatus(bus, BUS_STATUSES[i])
                }
            }
            trip?.let { t -> button(getString(R.string.label_current_trip), icon = R.drawable.ic_map) { findNavController().navigate(R.id.trip_detail, TripArgs.detail(t.id)) } }
            button(getString(R.string.view_trips), icon = R.drawable.ic_history) { findNavController().navigate(R.id.trips, TripArgs.forBus(bus.id, bus.label)) }
            if (!bus.driverPhone.isNullOrBlank()) button(getString(R.string.call) + " · " + (bus.driverName ?: ""), icon = R.drawable.ic_phone) { dial(bus.driverPhone) }
            button(getString(R.string.delete_bus), ActionsBuilder.Style.DANGER, R.drawable.ic_delete, enabled = !busy) {
                if (trip != null) { snack(R.string.bus_active_trip_block); return@button }
                requireContext().confirm(getString(R.string.delete_bus), getString(R.string.delete_bus_confirm, bus.label), getString(R.string.delete), true) { actions.deleteBus(bus) }
            }
        }
        s.section(null, emptyList(), null)
    }

    private fun chooseDriver(bus: Bus, all: List<Bus>, drivers: List<UserProfile>) {
        val active = drivers.filter { (it.status ?: "active") == "active" }
        if (active.isEmpty() && bus.driverId == null) { snack(R.string.no_drivers_to_assign); return }
        val labels = listOf(getString(R.string.remove_driver)) + active.map { d ->
            d.displayName + (all.firstOrNull { it.driverId == d.uid && it.id != bus.id }?.let { " · ${it.label}" } ?: "")
        }
        requireContext().pickOne(getString(R.string.assign_driver), labels, active.indexOfFirst { it.uid == bus.driverId } + 1) { i ->
            val driver = if (i == 0) null else active[i - 1]
            if (driver?.uid == bus.driverId) return@pickOne
            val moving = driver?.let { d -> all.firstOrNull { it.driverId == d.uid && it.id != bus.id } }
            val msg = if (driver == null) getString(R.string.unassign_bus_confirm, bus.driverName ?: "", bus.label)
            else listOfNotNull("${driver.displayName} → ${bus.label}", moving?.let { getString(R.string.driver_moves_bus, driver.displayName, it.label) }).joinToString("\n")
            requireContext().confirm(getString(R.string.assign_driver), msg, getString(R.string.confirm), destructive = driver == null) { actions.assignDriver(bus, driver, all) }
        }
    }

    private fun chooseRoute(bus: Bus, routes: List<BusRoute>) {
        val active = routes.filter { it.status == "active" || it.id == bus.routeId }
        if (active.isEmpty() && bus.routeId == null) { snack(R.string.no_routes_to_assign); return }
        val labels = listOf(getString(R.string.remove_route)) + active.map { it.name + " · " + getString(R.string.stops_count, it.stops.size) }
        requireContext().pickOne(getString(R.string.assign_route), labels, active.indexOfFirst { it.id == bus.routeId } + 1) { i ->
            val route = if (i == 0) null else active[i - 1]
            if (route?.id != bus.routeId) actions.assignRoute(bus, route, routes)
        }
    }

    private fun showLocation(loc: BusLocation?) {
        lastLoc = loc
        if (loc == null) { b.mapBox.isVisible = false; return }
        if (!b.mapBox.isVisible) {
            b.mapBox.isVisible = true
            MapSupport.attach(this, b.map) { m -> map = m; lastLoc?.let(::placeMarker) }
        } else placeMarker(loc)
    }

    private fun placeMarker(loc: BusLocation) {
        val m = map ?: return
        val pos = LatLng(loc.latitude, loc.longitude)
        val stale = FreshnessPolicy.of(loc.lastUpdate, System.currentTimeMillis()) != Freshness.LIVE || !loc.isActive
        val mk = marker
        if (mk == null) {
            marker = m.addMarker(MarkerOptions().position(pos).anchor(0.5f, 0.5f).icon(MapSupport.busIcon(requireContext(), stale)))
            m.moveCamera(CameraUpdateFactory.newLatLngZoom(pos, 15f))
        } else { animator.animateTo(mk, pos); mk.setIcon(MapSupport.busIcon(requireContext(), stale)) }
    }

    override fun onDestroyView() { animator.cancelAll(); map = null; marker = null; super.onDestroyView(); _b = null }
}

class BusEditFragment : Fragment() {
    private var _b: FragmentBusEditBinding? = null
    private val b get() = _b!!
    private val data by departmentData()
    private val actions by appViewModels { FleetActionsViewModel(it) }
    private val busId get() = arguments?.getString(ARG_BUS_ID)
    private var status = "active"
    private var filled = false

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentBusEditBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        screenTitle(getString(if (busId == null) R.string.add_bus else R.string.edit_bus))
        if (savedInstanceState != null) { filled = true; status = savedInstanceState.getString("status", "active") }
        bindEvents(actions)
        b.status.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, BUS_STATUSES.map { statusText(it) }))
        b.status.setText(statusText(status), false)
        b.status.setOnItemClickListener { _, _, pos, _ -> status = BUS_STATUSES[pos] }
        listOf(b.busNumber to b.busNumberLayout, b.registration to b.registrationLayout, b.capacity to b.capacityLayout)
            .forEach { (f, l) -> f.doAfterTextChanged { l.error = null } }
        collectWhileStarted(actions.busy) { b.progress.visibility = if (it) View.VISIBLE else View.INVISIBLE; b.save.isEnabled = !it }
        collectWhileStarted(data.buses) { ui ->
            val bus = busId?.let { id -> ui.dataOrNull?.firstOrNull { it.id == id } }
            if (!filled && bus != null) {
                filled = true
                b.busNumber.setText(bus.busNumber)
                b.registration.setText(bus.registrationNumber)
                b.capacity.setText(bus.capacity?.toString().orEmpty())
                b.vehicleModel.setText(bus.vehicleModel.orEmpty())
                status = bus.status
                b.status.setText(statusText(status), false)
            }
        }
        b.save.setOnClickListener { save() }
    }

    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); outState.putString("status", status) }

    private fun save() {
        val number = b.busNumber.text?.toString().orEmpty().trim()
        val reg = b.registration.text?.toString().orEmpty().trim()
        val cap = b.capacity.text?.toString().orEmpty().trim()
        var ok = true
        if (number.isEmpty()) { b.busNumberLayout.error = getString(R.string.error_bus_number); ok = false }
        if (!Validators.isValidRegistration(reg)) { b.registrationLayout.error = getString(R.string.error_registration); ok = false }
        if (!Validators.isValidCapacity(cap)) { b.capacityLayout.error = getString(R.string.error_capacity); ok = false }
        val dupe = data.buses.value.dataOrNull.orEmpty().any { it.id != busId && it.registrationNumber.equals(reg, true) }
        if (dupe) { b.registrationLayout.error = getString(R.string.error_registration_taken); ok = false }
        if (!ok) return
        actions.saveBus(busId, BusInput(reg, number, cap.toInt(), b.vehicleModel.text?.toString(), status))
    }

    override fun onDestroyView() { super.onDestroyView(); _b = null }
}

// ------------------------------------------------------------------------------------------- routes

class RoutesFragment : Fragment() {
    private var _b: FragmentListBinding? = null
    private val b get() = _b!!
    private val data by departmentData()
    private val query = MutableStateFlow("")

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentListBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val screen = ListScreen(b) { findNavController().navigate(R.id.route_detail, bundleOf(ARG_ROUTE_ID to it.id)) }
        screen.search(getString(R.string.search)) { query.value = it }
        screen.fab(getString(R.string.add_route)) { findNavController().navigate(R.id.route_edit) }
        collectWhileStarted(combine(data.routes, data.buses, query) { r, bu, q -> Triple(r, bu, q) }) { (ui, busesUi, q) ->
            val buses = busesUi.dataOrNull.orEmpty()
            val rows: UiState<List<Row>> = when (ui) {
                is UiState.Success -> UiState.Success(ui.data.filter { q.isBlank() || it.name.contains(q.trim(), true) || it.stops.any { s -> s.name.contains(q.trim(), true) } }.map { r ->
                    val using = buses.filter { it.routeId == r.id }.joinToString { it.label }
                    Row(r.id, r.name, getString(R.string.stops_count, r.stops.size) + (r.stops.firstOrNull()?.let { " · ${it.name} → ${r.stops.last().name}" } ?: ""),
                        using.ifBlank { null }?.let { getString(R.string.route_in_use, it) }, statusText(r.status), Formatters.statusColor(requireContext(), r.status), R.drawable.ic_route)
                })
                is UiState.Error -> ui
                UiState.Loading -> UiState.Loading
            }
            screen.render(rows, getString(R.string.no_routes), getString(R.string.no_routes_message), data::retry, getString(R.string.add_route) to { findNavController().navigate(R.id.route_edit) })
        }
    }

    override fun onDestroyView() { super.onDestroyView(); _b = null }
}

class RouteDetailFragment : Fragment() {
    private var _b: FragmentDetailBinding? = null
    private val b get() = _b!!
    private val data by departmentData()
    private val actions by appViewModels { FleetActionsViewModel(it) }
    private val routeId get() = requireArguments().getString(ARG_ROUTE_ID).orEmpty()
    private var map: GoogleMap? = null
    private var drawnFor: List<Stop>? = null
    private var current: BusRoute? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentDetailBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val screen = DetailScreen(b)
        bindEvents(actions)
        b.mapBox.isVisible = true
        MapSupport.attach(this, b.map) { m -> map = m; current?.let(::draw) }
        collectWhileStarted(combine(data.routes, data.buses, actions.busy) { r, bu, busy -> Triple(r, bu, busy) }) { (ui, busesUi, busy) ->
            when (ui) {
                UiState.Loading -> screen.state.loading()
                is UiState.Error -> screen.state.error(ErrorMessages.of(requireContext(), ui.cause), data::retry)
                is UiState.Success -> {
                    val r = ui.data.firstOrNull { it.id == routeId }
                    if (r == null) { if (!busy) screen.state.empty(getString(R.string.error_not_found)); return@collectWhileStarted }
                    screen.state.hide()
                    current = r
                    val buses = busesUi.dataOrNull.orEmpty()
                    val using = buses.filter { it.routeId == r.id }
                    screen.header(r.name, getString(R.string.stops_count, r.stops.size), statusText(r.status), Formatters.statusColor(requireContext(), r.status))
                    screen.fields(listOf(getString(R.string.label_bus) to (using.joinToString { it.label }.ifBlank { getString(R.string.not_assigned) })))
                    screen.actions {
                        button(getString(R.string.edit_route), ActionsBuilder.Style.PRIMARY, R.drawable.ic_edit, enabled = !busy) { findNavController().navigate(R.id.route_edit, bundleOf(ARG_ROUTE_ID to r.id)) }
                        button(getString(R.string.assign_to_bus_route), icon = R.drawable.ic_bus, enabled = !busy) {
                            val active = buses.filter { it.status != "inactive" }
                            if (active.isEmpty()) { snack(R.string.no_buses_message); return@button }
                            requireContext().pickOne(getString(R.string.assign_to_bus_route), active.map { it.label + (it.routeName?.let { n -> " · $n" } ?: "") }, active.indexOfFirst { it.routeId == r.id }) { i ->
                                if (active[i].routeId != r.id) actions.assignRoute(active[i], r, ui.data)
                            }
                        }
                        button(getString(R.string.delete_route), ActionsBuilder.Style.DANGER, R.drawable.ic_delete, enabled = !busy) {
                            requireContext().confirm(getString(R.string.delete_route), getString(R.string.delete_route_confirm, r.name), getString(R.string.delete), true) { actions.deleteRoute(r) }
                        }
                    }
                    screen.section(getString(R.string.label_stops), r.stops.sortedBy { it.order }.mapIndexed { i, s ->
                        Row("s$i", "${i + 1}. ${s.name}", String.format(Locale.US, "%.5f, %.5f", s.latitude, s.longitude), clickable = false, icon = R.drawable.ic_place)
                    }, getString(R.string.no_stops))
                    draw(r)
                }
            }
        }
    }

    private fun draw(r: BusRoute) {
        val m = map ?: return
        if (drawnFor == r.stops) return
        drawnFor = r.stops
        m.clear()
        val pts = r.stops.sortedBy { it.order }.filter { GeoMath.isValid(it.latitude, it.longitude) }
        if (pts.size >= 2) m.addPolyline(PolylineOptions().addAll(pts.map { it.point.toLatLng() }).width(10f).color(requireContext().getColor(R.color.sbt_primary)))
        pts.forEachIndexed { i, s -> m.addMarker(MarkerOptions().position(s.point.toLatLng()).title("${i + 1}. ${s.name}").icon(MapSupport.stopIcon(requireContext(), i == 0 || i == pts.lastIndex))) }
        MapSupport.fit(m, pts.map { it.point.toLatLng() }, 80)
    }

    override fun onDestroyView() { map = null; drawnFor = null; super.onDestroyView(); _b = null }
}

/** Holds the route being edited so it survives rotation and the trip to the stop picker. */
class RouteEditState : ViewModel() {
    var loaded = false
    var name = ""
    var status = "active"
    val stops = mutableListOf<Stop>()
    var dirty = false
}

class RouteEditFragment : Fragment() {
    private var _b: FragmentRouteEditBinding? = null
    private val b get() = _b!!
    private val data by departmentData()
    private val actions by appViewModels { FleetActionsViewModel(it) }
    private val st by appViewModels { RouteEditState() }
    private val routeId get() = arguments?.getString(ARG_ROUTE_ID)
    private val adapter = StopsAdapter()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentRouteEditBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        screenTitle(getString(if (routeId == null) R.string.add_route else R.string.edit_route))
        bindEvents(actions)
        b.stops.layoutManager = LinearLayoutManager(requireContext())
        b.stops.adapter = adapter
        b.status.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, ROUTE_STATUSES.map { statusText(it) }))
        b.status.setOnItemClickListener { _, _, pos, _ -> st.status = ROUTE_STATUSES[pos]; st.dirty = true }
        b.name.doAfterTextChanged { st.name = it?.toString().orEmpty(); b.nameLayout.error = null }
        b.addStop.setOnClickListener { openPicker(-1) }
        b.save.setOnClickListener { save() }
        collectWhileStarted(actions.busy) { b.progress.visibility = if (it) View.VISIBLE else View.INVISIBLE; b.save.isEnabled = !it }

        setFragmentResultListener(StopPickerFragment.RESULT) { _, res ->
            val idx = res.getInt("index", -1)
            val stop = Stop(res.getString("name").orEmpty(), res.getDouble("lat"), res.getDouble("lng"), 0)
            if (idx in st.stops.indices) st.stops[idx] = stop else st.stops.add(stop)
            st.dirty = true
            refresh()
        }
        if (routeId == null) { st.loaded = true; fill() } else {
            collectWhileStarted(data.routes) { ui ->
                if (st.loaded) return@collectWhileStarted
                ui.dataOrNull?.firstOrNull { it.id == routeId }?.let { r ->
                    st.loaded = true; st.name = r.name; st.status = r.status
                    st.stops.clear(); st.stops.addAll(r.stops.sortedBy { it.order })
                    fill()
                }
            }
        }
        if (st.loaded) fill()

        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!st.dirty) { isEnabled = false; findNavController().navigateUp(); return }
                requireContext().confirm(getString(R.string.discard_changes), "", getString(R.string.discard), true) { st.dirty = false; findNavController().navigateUp() }
            }
        })
    }

    private fun fill() {
        if (b.name.text?.toString() != st.name) b.name.setText(st.name)
        b.status.setText(statusText(st.status), false)
        refresh()
    }

    private fun refresh() {
        adapter.submit(st.stops.toList())
        b.stopsEmpty.isVisible = st.stops.isEmpty()
        b.stopsTitle.text = getString(R.string.label_stops) + " · " + getString(R.string.stops_count, st.stops.size)
        b.problems.isVisible = false
    }

    private fun openPicker(index: Int) {
        val s = st.stops.getOrNull(index)
        val ref = s ?: st.stops.lastOrNull()
        findNavController().navigate(R.id.stop_picker, bundleOf(
            "index" to index, "name" to s?.name, "hasPoint" to (s != null),
            "lat" to (ref?.latitude ?: 0.0), "lng" to (ref?.longitude ?: 0.0), "hasRef" to (ref != null),
        ))
    }

    private fun save() {
        val name = b.name.text?.toString().orEmpty().trim()
        val problems = Validators.routeProblems(name, st.stops)
        if (problems.isNotEmpty()) {
            if (name.length < 2) b.nameLayout.error = problems.first()
            b.problems.isVisible = true
            b.problems.text = problems.joinToString("\n")
            return
        }
        st.dirty = false
        actions.saveRoute(routeId, name, st.status, st.stops.mapIndexed { i, s -> s.copy(order = i) })
    }

    inner class StopsAdapter : RecyclerView.Adapter<StopsAdapter.VH>() {
        private var items: List<Stop> = emptyList()
        @SuppressLint("NotifyDataSetChanged")
        fun submit(list: List<Stop>) { items = list; notifyDataSetChanged() }

        inner class VH(val v: ItemStopEditBinding) : RecyclerView.ViewHolder(v.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = VH(ItemStopEditBinding.inflate(LayoutInflater.from(parent.context), parent, false))
        override fun getItemCount() = items.size
        override fun onBindViewHolder(h: VH, position: Int) {
            val s = items[position]
            h.v.stopName.text = "${position + 1}. ${s.name}"
            h.v.stopCoords.text = String.format(Locale.US, "%.5f, %.5f", s.latitude, s.longitude)
            h.v.stopDrag.visibility = View.INVISIBLE
            h.v.stopUp.isEnabled = position > 0
            h.v.stopUp.alpha = if (position > 0) 1f else 0.3f
            h.v.stopUp.setOnClickListener {
                val p = h.bindingAdapterPosition
                if (p > 0) { java.util.Collections.swap(st.stops, p, p - 1); st.dirty = true; refresh() }
            }
            h.v.stopEdit.setOnClickListener { openPicker(h.bindingAdapterPosition) }
            h.v.stopDelete.setOnClickListener {
                val p = h.bindingAdapterPosition
                requireContext().confirm(getString(R.string.delete_stop), st.stops[p].name, getString(R.string.delete), true) {
                    if (p in st.stops.indices) { st.stops.removeAt(p); st.dirty = true; refresh() }
                }
            }
        }
    }

    override fun onDestroyView() { super.onDestroyView(); _b = null }
}

/** Map-based stop picker: tap to place, optional "my location", name field; returns via fragment result. */
class StopPickerFragment : Fragment() {
    private var _b: FragmentStopPickerBinding? = null
    private val b get() = _b!!
    private var map: GoogleMap? = null
    private var marker: Marker? = null
    private var point: LatLng? = null

    private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) goToMyLocation() }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentStopPickerBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val args = requireArguments()
        screenTitle(getString(if (args.getInt("index", -1) >= 0) R.string.edit_stop else R.string.add_stop))
        if (savedInstanceState == null) b.name.setText(args.getString("name").orEmpty())
        if (args.getBoolean("hasPoint")) point = LatLng(args.getDouble("lat"), args.getDouble("lng"))
        savedInstanceState?.let { if (it.containsKey("plat")) point = LatLng(it.getDouble("plat"), it.getDouble("plng")) }
        b.name.doAfterTextChanged { b.nameLayout.error = null }
        MapSupport.attach(this, b.map) { m ->
            map = m
            val start = point ?: if (args.getBoolean("hasRef")) LatLng(args.getDouble("lat"), args.getDouble("lng")) else null
            if (start != null) m.moveCamera(CameraUpdateFactory.newLatLngZoom(start, 15f))
            point?.let(::place)
            m.setOnMapClickListener { place(it) }
            if (start == null) goToMyLocation()
        }
        b.myLocation.setOnClickListener {
            if (hasLocation()) goToMyLocation() else locationPermission.launch(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        b.done.setOnClickListener {
            val name = b.name.text?.toString().orEmpty().trim()
            val p = point
            if (name.isEmpty()) { b.nameLayout.error = getString(R.string.error_stop_name); return@setOnClickListener }
            if (p == null || !GeoMath.isValid(p.latitude, p.longitude)) { snack(R.string.error_stop_location); return@setOnClickListener }
            setFragmentResult(RESULT, bundleOf("index" to args.getInt("index", -1), "name" to name, "lat" to p.latitude, "lng" to p.longitude))
            findNavController().navigateUp()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        point?.let { outState.putDouble("plat", it.latitude); outState.putDouble("plng", it.longitude) }
    }

    private fun place(p: LatLng) {
        point = p
        val m = map ?: return
        val mk = marker
        if (mk == null) marker = m.addMarker(MarkerOptions().position(p).icon(MapSupport.stopIcon(requireContext(), true))) else mk.position = p
        b.coords.text = String.format(Locale.US, "%.6f, %.6f", p.latitude, p.longitude)
    }

    private fun hasLocation() = ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun goToMyLocation() {
        if (!hasLocation()) return
        LocationServices.getFusedLocationProviderClient(requireContext()).getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null)
            .addOnSuccessListener { loc -> if (loc != null && _b != null) map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(loc.latitude, loc.longitude), 16f)) }
    }

    override fun onDestroyView() { map = null; marker = null; super.onDestroyView(); _b = null }

    companion object { const val RESULT = "stop_picker_result" }
}

