package com.schoolbustracker.icc.presentation.department

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.viewModelScope
import androidx.navigation.fragment.findNavController
import com.schoolbustracker.icc.R
import com.schoolbustracker.icc.databinding.FragmentAssignStudentBinding
import com.schoolbustracker.icc.databinding.FragmentDetailBinding
import com.schoolbustracker.icc.databinding.FragmentListBinding
import com.schoolbustracker.icc.di.AppContainer
import com.schoolbustracker.icc.domain.models.Bus
import com.schoolbustracker.icc.domain.models.BusRoute
import com.schoolbustracker.icc.domain.models.StudentAssignment
import com.schoolbustracker.icc.domain.models.UserProfile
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
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

const val ARG_UID = "uid"

/** Department writes on members. Status changes and approvals go through callables only (contract). */
class MemberActionsViewModel(c: AppContainer) : ActionViewModel(c) {
    private val inst get() = c.session.granted?.profile?.institutionId.orEmpty()

    fun setStatus(uid: String, active: Boolean) =
        action(R.string.status_updated) { c.memberRepository.setStatus(uid, if (active) "active" else "inactive") }

    fun clearAssignment(student: UserProfile) =
        action(R.string.assignment_cleared) { c.memberRepository.clearStudentAssignment(inst, student) }

    fun assign(student: UserProfile, bus: Bus, route: BusRoute?, pickup: String?, drop: String?) =
        action(R.string.assignment_saved, finish = true) { c.memberRepository.assignStudent(inst, student, bus, route, pickup, drop) }

    fun approve(uid: String, role: String) = action(R.string.approved_msg, finish = true) { c.memberRepository.approve(uid, role) }
    fun reject(uid: String) = action(R.string.rejected_msg, finish = true) { c.memberRepository.reject(uid) }

    fun assignDriver(bus: Bus, driver: UserProfile?, allBuses: List<Bus>) =
        action(if (driver == null) R.string.driver_unassigned else R.string.driver_assigned) { c.fleetRepository.assignDriver(inst, bus, driver, allBuses) }
}

private fun Fragment.statusRowColor(status: String?) = Formatters.statusColor(requireContext(), status ?: "active")

// ------------------------------------------------------------------------------------------- students

class StudentsFragment : Fragment() {
    private var _b: FragmentListBinding? = null
    private val b get() = _b!!
    private val data by departmentData()
    private val query = MutableStateFlow("")
    private val filter = MutableStateFlow(0)

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentListBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val screen = ListScreen(b) { findNavController().navigate(R.id.student_detail, bundleOf(ARG_UID to it.id)) }
        screen.search(getString(R.string.search_students_hint)) { query.value = it }
        screen.chips(listOf(getString(R.string.all), getString(R.string.filter_assigned), getString(R.string.filter_unassigned), getString(R.string.filter_inactive)), filter.value) { filter.value = it }
        screen.fab(getString(R.string.add_student)) { findNavController().navigate(R.id.dept_pending) }
        collectWhileStarted(combine(data.students, data.buses, query, filter) { s, bu, q, f -> Quad(s, bu, q, f) }) { (ui, busesUi, q, f) ->
            val buses = busesUi.dataOrNull.orEmpty().associateBy { it.id }
            val rows: UiState<List<Row>> = when (ui) {
                is UiState.Success -> UiState.Success(ui.data.filter { matches(it, q) && when (f) {
                    1 -> it.assignedBusId != null
                    2 -> it.assignedBusId == null
                    3 -> (it.status ?: "active") != "active"
                    else -> true
                } }.map { p ->
                    Row(
                        id = p.uid, title = p.displayName,
                        subtitle = listOfNotNull(p.studentCode, p.email).joinToString(" · "),
                        meta = p.assignedBusId?.let { id -> listOfNotNull(buses[id]?.label ?: getString(R.string.label_bus), p.pickupStop).joinToString(" · ") } ?: getString(R.string.not_assigned),
                        status = Formatters.statusLabel(p.status ?: "active"), statusColor = statusRowColor(p.status), icon = R.drawable.ic_person,
                    )
                })
                is UiState.Error -> ui
                UiState.Loading -> UiState.Loading
            }
            screen.render(rows, getString(R.string.no_students), getString(R.string.no_students_message), data::retry)
        }
    }

    private fun matches(p: UserProfile, q: String): Boolean {
        val t = q.trim().lowercase()
        if (t.isEmpty()) return true
        return listOfNotNull(p.name, p.email, p.phone, p.studentCode).any { it.lowercase().contains(t) } ||
            (p.phone?.filter { it.isDigit() }?.contains(t.filter { it.isDigit() }.ifEmpty { "\u0000" }) == true)
    }

    override fun onDestroyView() { super.onDestroyView(); _b = null }
}

data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

class StudentDetailFragment : Fragment() {
    private var _b: FragmentDetailBinding? = null
    private val b get() = _b!!
    private val data by departmentData()
    private val actions by appViewModels { MemberActionsViewModel(it) }
    private val uid get() = requireArguments().getString(ARG_UID).orEmpty()
    private val assignmentVm by appViewModels { AssignmentObserver(it, requireArguments().getString(ARG_UID).orEmpty()) }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentDetailBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val screen = DetailScreen(b)
        bindEvents(actions) {}
        collectWhileStarted(combine(data.students, data.buses, assignmentVm.assignment, actions.busy) { s, bu, a, busy -> Quad(s, bu, a, busy) }) { (ui, busesUi, assignment, busy) ->
            when (ui) {
                UiState.Loading -> screen.state.loading()
                is UiState.Error -> screen.state.error(ErrorMessages.of(requireContext(), ui.cause), data::retry)
                is UiState.Success -> {
                    val p = ui.data.firstOrNull { it.uid == uid }
                    if (p == null) { screen.state.empty(getString(R.string.error_not_found)); return@collectWhileStarted }
                    screen.state.hide()
                    render(screen, p, busesUi.dataOrNull.orEmpty(), assignment, busy)
                }
            }
        }
    }

    private fun render(s: DetailScreen, p: UserProfile, buses: List<Bus>, a: StudentAssignment?, busy: Boolean) {
        val bus = buses.firstOrNull { it.id == p.assignedBusId }
        val status = p.status ?: "active"
        s.header(p.displayName, getString(R.string.role_student), Formatters.statusLabel(status), statusRowColor(status))
        s.fields(
            listOf(
                getString(R.string.label_student_id) to p.studentCode,
                getString(R.string.label_email) to p.email,
                getString(R.string.label_phone) to p.phone,
                getString(R.string.label_bus) to (bus?.label ?: p.assignedBusId?.let { getString(R.string.unknown) } ?: getString(R.string.not_assigned)),
                getString(R.string.label_route) to bus?.routeName,
                getString(R.string.label_pickup) to p.pickupStop,
                getString(R.string.label_drop) to p.dropStop,
                getString(R.string.label_assignment) to (a?.let { Formatters.statusLabel(it.status) + " · " + Formatters.dateTime(requireContext(), it.updatedAt) } ?: getString(R.string.not_assigned)),
            ),
        )
        s.actions {
            button(getString(if (p.assignedBusId == null) R.string.assign_bus_route else R.string.change_assignment), ActionsBuilder.Style.PRIMARY, R.drawable.ic_bus, enabled = !busy && status == "active") {
                findNavController().navigate(R.id.assign_student, bundleOf(ARG_UID to p.uid))
            }
            if (p.assignedBusId != null) button(getString(R.string.clear_assignment), enabled = !busy) {
                requireContext().confirm(getString(R.string.clear_assignment), getString(R.string.clear_assignment_confirm, p.displayName), getString(R.string.clear_assignment), true) { actions.clearAssignment(p) }
            }
            if (!p.phone.isNullOrBlank()) button(getString(R.string.call), icon = R.drawable.ic_phone) { dial(p.phone) }
            statusButtons(this, p, busy)
            note(getString(R.string.member_read_only_note))
        }
        s.section(null, emptyList(), null)
    }

    private fun statusButtons(ab: ActionsBuilder, p: UserProfile, busy: Boolean) = statusActions(ab, p, busy, actions)

    override fun onDestroyView() { super.onDestroyView(); _b = null }
}

/** Activate / deactivate via the departmentSetUserStatus callable; suspended accounts stay with the Main Admin. */
fun Fragment.statusActions(ab: ActionsBuilder, p: UserProfile, busy: Boolean, actions: MemberActionsViewModel) {
    when (p.status ?: "active") {
        "suspended" -> ab.note(getString(R.string.suspended_note))
        "active" -> ab.button(getString(R.string.deactivate), ActionsBuilder.Style.SOFT, R.drawable.ic_lock, enabled = !busy) {
            requireContext().confirm(getString(R.string.deactivate), getString(R.string.deactivate_confirm, p.displayName), getString(R.string.deactivate), true) { actions.setStatus(p.uid, false) }
        }
        else -> ab.button(getString(R.string.activate), ActionsBuilder.Style.SECONDARY, R.drawable.ic_check, enabled = !busy) {
            requireContext().confirm(getString(R.string.activate), getString(R.string.activate_confirm, p.displayName), getString(R.string.activate)) { actions.setStatus(p.uid, true) }
        }
    }
}

class AssignmentObserver(c: AppContainer, uid: String) : androidx.lifecycle.ViewModel() {
    val assignment: StateFlow<StudentAssignment?> = c.memberRepository.observeAssignment(uid).catch { emit(null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

class AssignStudentFragment : Fragment() {
    private var _b: FragmentAssignStudentBinding? = null
    private val b get() = _b!!
    private val data by departmentData()
    private val actions by appViewModels { MemberActionsViewModel(it) }
    private val uid get() = requireArguments().getString(ARG_UID).orEmpty()
    private var buses: List<Bus> = emptyList()
    private var routes: List<BusRoute> = emptyList()
    private var student: UserProfile? = null
    private var selectedBus: Bus? = null
    private var pickup: String? = null
    private var drop: String? = null
    private var initialised = false

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentAssignStudentBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        bindEvents(actions)
        collectWhileStarted(actions.busy) { b.progress.visibility = if (it) View.VISIBLE else View.INVISIBLE; b.save.isEnabled = !it }
        collectWhileStarted(combine(data.students, data.buses, data.routes) { s, bu, r -> Triple(s, bu, r) }) { (s, bu, r) ->
            student = s.dataOrNull?.firstOrNull { it.uid == uid }
            buses = bu.dataOrNull.orEmpty().filter { it.status == "active" || it.id == student?.assignedBusId }
            routes = r.dataOrNull.orEmpty()
            student?.let {
                b.studentName.text = it.displayName
                b.studentMeta.text = listOfNotNull(it.studentCode, it.email).joinToString(" · ")
            }
            b.busLayout.helperText = if (buses.isEmpty() && bu is UiState.Success) getString(R.string.no_buses_for_assignment) else null
            b.bus.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, buses.map { it.label + (it.routeName?.let { n -> " · $n" } ?: "") }))
            if (!initialised && student != null && bu is UiState.Success) {
                initialised = true
                pickup = student?.pickupStop; drop = student?.dropStop
                buses.firstOrNull { it.id == student?.assignedBusId }?.let { selectBus(it, keepStops = true) }
            } else selectedBus?.let { cur -> buses.firstOrNull { it.id == cur.id }?.let { selectBus(it, keepStops = true) } }
        }
        b.bus.setOnItemClickListener { _, _, pos, _ -> b.busLayout.error = null; selectBus(buses[pos], keepStops = false) }
        b.pickup.setOnItemClickListener { parent, _, pos, _ -> pickup = parent.getItemAtPosition(pos) as String; b.pickupLayout.error = null }
        b.drop.setOnItemClickListener { parent, _, pos, _ ->
            val v = parent.getItemAtPosition(pos) as String
            drop = if (v == getString(R.string.none)) null else v
        }
        b.save.setOnClickListener { save() }
    }

    private fun routeOf(bus: Bus?) = bus?.routeId?.let { id -> routes.firstOrNull { it.id == id } }

    private fun selectBus(bus: Bus, keepStops: Boolean) {
        selectedBus = bus
        b.bus.setText(bus.label + (bus.routeName?.let { " · $it" } ?: ""), false)
        val route = routeOf(bus)
        val stops = route?.stops?.sortedBy { it.order }?.map { it.name }.orEmpty()
        b.routeInfo.text = route?.let { "${getString(R.string.label_route)}: ${it.name} · ${getString(R.string.stops_count, it.stops.size)}" } ?: getString(R.string.bus_has_no_route)
        b.pickupLayout.isEnabled = stops.isNotEmpty()
        b.dropLayout.isEnabled = stops.isNotEmpty()
        if (!keepStops || pickup !in stops) pickup = null
        if (!keepStops || (drop != null && drop !in stops)) drop = null
        b.pickup.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, stops))
        b.drop.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, listOf(getString(R.string.none)) + stops))
        b.pickup.setText(pickup.orEmpty(), false)
        b.drop.setText(drop.orEmpty(), false)
    }

    private fun save() {
        val s = student ?: return
        val bus = selectedBus ?: run { b.busLayout.error = getString(R.string.error_choose_bus); return }
        val route = routeOf(bus)
        if (route != null && pickup == null) { b.pickupLayout.error = getString(R.string.error_required); return }
        actions.assign(s, bus, route, pickup, drop)
    }

    override fun onDestroyView() { super.onDestroyView(); _b = null }
}

// ------------------------------------------------------------------------------------------- drivers

class DriversFragment : Fragment() {
    private var _b: FragmentListBinding? = null
    private val b get() = _b!!
    private val data by departmentData()
    private val query = MutableStateFlow("")

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentListBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val screen = ListScreen(b) { findNavController().navigate(R.id.driver_detail, bundleOf(ARG_UID to it.id)) }
        screen.search(getString(R.string.search)) { query.value = it }
        screen.fab(getString(R.string.add_driver)) { findNavController().navigate(R.id.dept_pending) }
        collectWhileStarted(combine(data.drivers, data.buses, data.driverStatus, query) { d, bu, st, q -> Quad(d, bu, st, q) }) { (ui, busesUi, statusUi, q) ->
            val buses = busesUi.dataOrNull.orEmpty()
            val status = statusUi.dataOrNull.orEmpty()
            val rows: UiState<List<Row>> = when (ui) {
                is UiState.Success -> UiState.Success(ui.data.filter { q.isBlank() || listOfNotNull(it.name, it.email, it.phone).any { f -> f.contains(q.trim(), true) } }.map { p ->
                    val bus = buses.firstOrNull { it.driverId == p.uid } ?: buses.firstOrNull { it.id == p.assignedBusId }
                    val live = status[p.uid]
                    val liveLabel = when {
                        (p.status ?: "active") != "active" -> Formatters.statusLabel(p.status)
                        live?.status == "on_trip" && live.online -> getString(R.string.label_on_trip)
                        live?.online == true -> getString(R.string.label_online)
                        else -> getString(R.string.label_offline)
                    }
                    Row(
                        id = p.uid, title = p.displayName, subtitle = bus?.label ?: getString(R.string.no_bus_assigned), meta = p.phone,
                        status = liveLabel,
                        statusColor = Formatters.statusColor(requireContext(), when (liveLabel) { getString(R.string.label_on_trip) -> "live"; getString(R.string.label_online) -> "active"; getString(R.string.label_offline) -> "offline"; else -> p.status }),
                        icon = R.drawable.ic_person,
                    )
                })
                is UiState.Error -> ui
                UiState.Loading -> UiState.Loading
            }
            screen.render(rows, getString(R.string.no_drivers), getString(R.string.no_drivers_message), data::retry)
        }
    }

    override fun onDestroyView() { super.onDestroyView(); _b = null }
}

class DriverDetailFragment : Fragment() {
    private var _b: FragmentDetailBinding? = null
    private val b get() = _b!!
    private val data by departmentData()
    private val actions by appViewModels { MemberActionsViewModel(it) }
    private val uid get() = requireArguments().getString(ARG_UID).orEmpty()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentDetailBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val screen = DetailScreen(b)
        bindEvents(actions) {}
        val liveBits = combine(data.driverStatus, data.activeTrips, data.busLocations) { st, t, l -> Triple(st.dataOrNull.orEmpty(), t.dataOrNull.orEmpty(), l.dataOrNull.orEmpty()) }
        collectWhileStarted(combine(data.drivers, data.buses, liveBits, actions.busy) { d, bu, lv, busy -> Quad(d, bu, lv, busy) }) { (ui, busesUi, live, busy) ->
            when (ui) {
                UiState.Loading -> screen.state.loading()
                is UiState.Error -> screen.state.error(ErrorMessages.of(requireContext(), ui.cause), data::retry)
                is UiState.Success -> {
                    val p = ui.data.firstOrNull { it.uid == uid }
                    if (p == null) { screen.state.empty(getString(R.string.error_not_found)); return@collectWhileStarted }
                    screen.state.hide()
                    val buses = busesUi.dataOrNull.orEmpty()
                    val bus = buses.firstOrNull { it.driverId == p.uid } ?: buses.firstOrNull { it.id == p.assignedBusId }
                    val st = live.first[p.uid]
                    val trip = live.second.firstOrNull { it.driverId == p.uid }
                    val loc = bus?.let { live.third[it.id] }
                    val status = p.status ?: "active"
                    screen.header(p.displayName, getString(R.string.role_driver), Formatters.statusLabel(status), statusRowColor(status))
                    screen.fields(
                        listOf(
                            getString(R.string.label_email) to p.email,
                            getString(R.string.label_phone) to p.phone,
                            getString(R.string.label_bus) to (bus?.label ?: getString(R.string.no_bus_assigned)),
                            getString(R.string.label_route) to bus?.routeName,
                            getString(R.string.label_live_status) to when {
                                st == null -> getString(R.string.label_offline)
                                st.online && st.status == "on_trip" -> getString(R.string.label_on_trip)
                                st.online -> getString(R.string.label_online)
                                else -> getString(R.string.label_offline) + " · " + Formatters.relative(st.updatedAt)
                            },
                            getString(R.string.label_current_trip) to (trip?.let { getString(R.string.trip_active) + " · " + Formatters.dateTime(requireContext(), it.startTime) } ?: getString(R.string.no_active_trip)),
                            getString(R.string.label_last_location) to (loc?.let { Formatters.lastUpdate(requireContext(), it.lastUpdate) } ?: getString(R.string.no_location_yet)),
                            getString(R.string.label_speed) to loc?.speedKmh?.let { getString(R.string.speed_x, String.format(java.util.Locale.getDefault(), "%.0f", it)) },
                        ),
                    )
                    screen.actions {
                        button(getString(R.string.assign_to_bus), ActionsBuilder.Style.PRIMARY, R.drawable.ic_bus, enabled = !busy && status == "active") { chooseBus(p, buses) }
                        if (bus != null && bus.driverId == p.uid) button(getString(R.string.unassign_bus), enabled = !busy) {
                            requireContext().confirm(getString(R.string.unassign_bus), getString(R.string.unassign_bus_confirm, p.displayName, bus.label), getString(R.string.unassign_bus), true) {
                                actions.assignDriver(bus, null, buses)
                            }
                        }
                        trip?.let { t -> button(getString(R.string.label_current_trip), icon = R.drawable.ic_map) { findNavController().navigate(R.id.trip_detail, TripArgs.detail(t.id)) } }
                        if (loc != null) button(getString(R.string.view_on_map), icon = R.drawable.ic_place) { findNavController().navigate(R.id.dept_live, bundleOf("focusBusId" to loc.busId)) }
                        button(getString(R.string.view_trips), icon = R.drawable.ic_history) { findNavController().navigate(R.id.trips, TripArgs.forDriver(p.uid, p.displayName)) }
                        if (!p.phone.isNullOrBlank()) button(getString(R.string.call), icon = R.drawable.ic_phone) { dial(p.phone) }
                        statusActions(this, p, busy, actions)
                        note(getString(R.string.member_read_only_note))
                    }
                    screen.section(null, emptyList(), null)
                }
            }
        }
    }

    private fun chooseBus(driver: UserProfile, buses: List<Bus>) {
        val options = buses.filter { it.status == "active" }
        if (options.isEmpty()) { snack(R.string.no_buses_message); return }
        val labels = options.map { b -> b.label + (b.driverName?.takeIf { b.driverId != driver.uid }?.let { " · $it" } ?: "") }
        requireContext().pickOne(getString(R.string.assign_to_bus), labels, options.indexOfFirst { it.driverId == driver.uid }) { i ->
            val target = options[i]
            if (target.driverId == driver.uid) return@pickOne
            val current = buses.firstOrNull { it.driverId == driver.uid }
            requireContext().confirm(
                getString(R.string.assign_to_bus),
                listOfNotNull(
                    "${driver.displayName} → ${target.label}",
                    current?.let { getString(R.string.driver_moves_bus, driver.displayName, it.label) },
                    target.driverName?.takeIf { target.driverId != null }?.let { "${target.label}: $it → ${getString(R.string.remove_driver)}" },
                ).joinToString("\n"),
                getString(R.string.confirm),
            ) { actions.assignDriver(target, driver, buses) }
        }
    }

    override fun onDestroyView() { super.onDestroyView(); _b = null }
}

// ------------------------------------------------------------------------------------------- pending registrations

class PendingFragment : Fragment() {
    private var _b: FragmentListBinding? = null
    private val b get() = _b!!
    private val data by departmentData()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentListBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val screen = ListScreen(b) { findNavController().navigate(R.id.pending_detail, bundleOf(ARG_UID to it.id)) }
        collectWhileStarted(data.pending) { ui ->
            val rows: UiState<List<Row>> = when (ui) {
                is UiState.Success -> UiState.Success(ui.data.map { p ->
                    Row(p.uid, p.displayName, listOfNotNull(p.email, p.phone).joinToString(" · "), Formatters.dateTime(requireContext(), p.createdAt),
                        Formatters.statusLabel(p.approvalStatus ?: "pending"), Formatters.statusColor(requireContext(), "pending"), R.drawable.ic_pending)
                })
                is UiState.Error -> ui
                UiState.Loading -> UiState.Loading
            }
            screen.render(rows, getString(R.string.no_pending), getString(R.string.no_pending_message), data::retry)
        }
    }

    override fun onDestroyView() { super.onDestroyView(); _b = null }
}

class PendingDetailFragment : Fragment() {
    private var _b: FragmentDetailBinding? = null
    private val b get() = _b!!
    private val data by departmentData()
    private val actions by appViewModels { MemberActionsViewModel(it) }
    private val uid get() = requireArguments().getString(ARG_UID).orEmpty()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentDetailBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val screen = DetailScreen(b)
        bindEvents(actions)
        collectWhileStarted(combine(data.pending, actions.busy) { p, busy -> p to busy }) { (ui, busy) ->
            when (ui) {
                UiState.Loading -> screen.state.loading()
                is UiState.Error -> screen.state.error(ErrorMessages.of(requireContext(), ui.cause), data::retry)
                is UiState.Success -> {
                    val p = ui.data.firstOrNull { it.uid == uid }
                    if (p == null) {
                        // Approved/rejected meanwhile (here or on the admin website).
                        if (!busy) screen.state.empty(getString(R.string.no_pending), null, getString(R.string.back)) { findNavController().navigateUp() }
                        return@collectWhileStarted
                    }
                    screen.state.hide()
                    screen.header(p.displayName, p.email, Formatters.statusLabel(p.approvalStatus ?: "pending"), Formatters.statusColor(requireContext(), "pending"))
                    screen.fields(
                        listOf(
                            getString(R.string.label_phone) to p.phone,
                            getString(R.string.label_student_id) to p.studentCode,
                            getString(R.string.label_address) to p.address,
                            getString(R.string.label_requested_institution) to p.requestedInstitutionName,
                            getString(R.string.label_requested) to Formatters.dateTime(requireContext(), p.createdAt),
                        ),
                    )
                    screen.actions {
                        button(getString(R.string.approve_student), ActionsBuilder.Style.PRIMARY, R.drawable.ic_check, enabled = !busy) {
                            requireContext().confirm(getString(R.string.approve_student), getString(R.string.approve_confirm, p.displayName, getString(R.string.role_student)), getString(R.string.approve_student)) { actions.approve(p.uid, "student") }
                        }
                        button(getString(R.string.approve_driver), ActionsBuilder.Style.SECONDARY, R.drawable.ic_bus, enabled = !busy) {
                            requireContext().confirm(getString(R.string.approve_driver), getString(R.string.approve_confirm, p.displayName, getString(R.string.role_driver)), getString(R.string.approve_driver)) { actions.approve(p.uid, "driver") }
                        }
                        button(getString(R.string.reject), ActionsBuilder.Style.SOFT, R.drawable.ic_close, enabled = !busy) {
                            requireContext().confirm(getString(R.string.reject), getString(R.string.reject_confirm, p.displayName), getString(R.string.reject), true) { actions.reject(p.uid) }
                        }
                        if (!p.phone.isNullOrBlank()) button(getString(R.string.call), icon = R.drawable.ic_phone) { dial(p.phone) }
                    }
                    screen.section(null, emptyList(), null)
                }
            }
        }
    }

    override fun onDestroyView() { super.onDestroyView(); _b = null }
}
