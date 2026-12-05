package com.schoolbustracker.icc.presentation.department

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.findNavController
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.MarkerOptions
import com.google.android.material.chip.Chip
import com.schoolbustracker.icc.R
import com.schoolbustracker.icc.databinding.FragmentDetailBinding
import com.schoolbustracker.icc.databinding.FragmentListBinding
import com.schoolbustracker.icc.databinding.FragmentMapScreenBinding
import com.schoolbustracker.icc.databinding.FragmentSendNotificationBinding
import com.schoolbustracker.icc.di.AppContainer
import com.schoolbustracker.icc.domain.logic.Freshness
import com.schoolbustracker.icc.domain.logic.FreshnessPolicy
import com.schoolbustracker.icc.domain.logic.Validators
import com.schoolbustracker.icc.domain.models.Bus
import com.schoolbustracker.icc.domain.models.SosAlert
import com.schoolbustracker.icc.maps.MapSupport
import com.schoolbustracker.icc.maps.MarkerAnimator
import com.schoolbustracker.icc.presentation.common.ActionViewModel
import com.schoolbustracker.icc.presentation.common.ActionsBuilder
import com.schoolbustracker.icc.presentation.common.DetailScreen
import com.schoolbustracker.icc.presentation.common.Formatters
import com.schoolbustracker.icc.presentation.common.ListScreen
import com.schoolbustracker.icc.presentation.common.Row
import com.schoolbustracker.icc.presentation.common.UiEvent
import com.schoolbustracker.icc.presentation.common.appViewModels
import com.schoolbustracker.icc.presentation.common.bindEvents
import com.schoolbustracker.icc.presentation.common.collectWhileStarted
import com.schoolbustracker.icc.presentation.common.confirm
import com.schoolbustracker.icc.presentation.common.dial
import com.schoolbustracker.icc.presentation.common.inputDialog
import com.schoolbustracker.icc.presentation.common.openInMaps
import com.schoolbustracker.icc.presentation.trips.TripArgs
import com.schoolbustracker.icc.utils.ErrorMessages
import com.schoolbustracker.icc.utils.UiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import java.util.Locale

// ------------------------------------------------------------------------------------------- live fleet map

/** All of the institution's buses on one map; markers move in place, nothing is redrawn per update. */
class FleetMapFragment : Fragment() {
    private var _b: FragmentMapScreenBinding? = null
    private val b get() = _b!!
    private val data by departmentData()
    private var map: GoogleMap? = null
    private val markers = HashMap<String, Marker>()
    private val staleState = HashMap<String, Boolean>()
    private val animator = MarkerAnimator()
    private var selected: String? = null
    private var fitted = false

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentMapScreenBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        selected = savedInstanceState?.getString("sel") ?: arguments?.getString("focusBusId")
        MapSupport.attach(this, b.map) { m ->
            map = m
            m.setOnMarkerClickListener { mk -> selected = mk.tag as? String; renderPanel(); false }
            m.setOnMapClickListener { selected = null; renderPanel() }
            update()
        }
        b.recenter.setOnClickListener { fitted = false; update(forceFit = true) }
        collectWhileStarted(combine(data.busLocations, data.buses, data.activeTrips) { l, bu, t -> Triple(l, bu, t) }) { update() }
    }

    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); outState.putString("sel", selected) }

    private fun update(forceFit: Boolean = false) {
        val m = map
        val locs = data.busLocations.value.dataOrNull.orEmpty()
        val buses = data.buses.value.dataOrNull.orEmpty().associateBy { it.id }
        val now = System.currentTimeMillis()
        if (m != null) {
            (markers.keys - locs.keys).forEach { markers.remove(it)?.remove(); staleState.remove(it) }
            locs.forEach { (id, loc) ->
                val pos = LatLng(loc.latitude, loc.longitude)
                val stale = !Dept.busLive(loc, now)
                val title = buses[id]?.label ?: id
                val mk = markers[id]
                if (mk == null) {
                    markers[id] = m.addMarker(MarkerOptions().position(pos).anchor(0.5f, 0.5f).title(title).icon(MapSupport.busIcon(requireContext(), stale)))!!.also { it.tag = id }
                    staleState[id] = stale
                } else {
                    animator.animateTo(mk, pos)
                    mk.title = title
                    if (staleState[id] != stale) { mk.setIcon(MapSupport.busIcon(requireContext(), stale)); staleState[id] = stale }
                }
            }
            if ((!fitted || forceFit) && locs.isNotEmpty()) {
                val focus = selected?.let { locs[it] }
                if (focus != null) MapSupport.fit(m, listOf(LatLng(focus.latitude, focus.longitude)), 120)
                else MapSupport.fit(m, locs.values.map { LatLng(it.latitude, it.longitude) }, 120)
                fitted = true
            }
        }
        renderPanel()
    }

    private fun renderPanel() {
        val ctx = context ?: return
        val locs = data.busLocations.value.dataOrNull.orEmpty()
        val buses = data.buses.value.dataOrNull.orEmpty()
        val trips = data.activeTrips.value.dataOrNull.orEmpty()
        val now = System.currentTimeMillis()
        b.panelActions.removeAllViews()
        val locErr = data.busLocations.value as? UiState.Error
        val sel = selected?.let { id -> locs[id]?.let { id to it } }
        if (sel == null) {
            b.panelTitle.text = getString(R.string.nav_live_tracking)
            val live = locs.values.count { Dept.busLive(it, now) }
            b.panelStatus.isVisible = false
            b.panelLine1.text = when {
                locErr != null -> ErrorMessages.of(ctx, locErr.cause)
                locs.isEmpty() -> getString(R.string.no_live_buses)
                else -> getString(R.string.buses_live_count, live, buses.size)
            }
            b.panelLine2.text = null; b.panelLine3.text = null
            if (locErr != null) ActionsBuilder(b.panelActions).button(getString(R.string.retry)) { data.retry() }
            return
        }
        val (id, loc) = sel
        val bus = buses.firstOrNull { it.id == id }
        val trip = trips.firstOrNull { it.busId == id }
        val fresh = FreshnessPolicy.of(loc.lastUpdate, now)
        b.panelTitle.text = bus?.label ?: id
        b.panelStatus.isVisible = true
        val liveNow = Dept.busLive(loc, now)
        b.panelStatus.text = if (liveNow) getString(R.string.label_online) else getString(R.string.label_offline)
        b.panelStatus.setTextColor(Formatters.statusColor(ctx, if (liveNow) "live" else "offline"))
        b.panelLine1.text = listOfNotNull(bus?.registrationNumber?.ifBlank { null }, bus?.driverName, bus?.routeName).joinToString(" · ")
        b.panelLine2.text = listOfNotNull(
            trip?.let { getString(R.string.trip_active) + " · " + Formatters.time(ctx, it.startTime) } ?: getString(R.string.no_active_trip),
            loc.speedKmh?.takeIf { fresh == Freshness.LIVE }?.let { getString(R.string.speed_x, String.format(Locale.getDefault(), "%.0f", it)) },
        ).joinToString(" · ")
        b.panelLine3.text = Formatters.lastUpdate(ctx, loc.lastUpdate)
        val ab = ActionsBuilder(b.panelActions)
        bus?.let { ab.button(getString(R.string.label_bus), icon = R.drawable.ic_bus) { findNavController().navigate(R.id.bus_detail, bundleOf(ARG_BUS_ID to it.id)) } }
        trip?.let { t -> ab.button(getString(R.string.label_current_trip), icon = R.drawable.ic_route) { findNavController().navigate(R.id.trip_detail, TripArgs.detail(t.id)) } }
    }

    override fun onDestroyView() {
        animator.cancelAll(); markers.clear(); staleState.clear(); map = null; fitted = false
        super.onDestroyView(); _b = null
    }
}

// ------------------------------------------------------------------------------------------- send notification

class SendNotificationViewModel(c: AppContainer) : ActionViewModel(c) {
    fun send(title: String, message: String, type: String, roles: List<String>, busId: String?) {
        action(null) {
            val n = c.memberRepository.sendInstitutionNotification(title, message, type, roles, busId)
            emit(UiEvent.Message(R.string.sent_to_x, listOf(n)))
            emit(UiEvent.Done)
        }
    }
}

class SendNotificationFragment : Fragment() {
    private var _b: FragmentSendNotificationBinding? = null
    private val b get() = _b!!
    private val data by departmentData()
    private val vm by appViewModels { SendNotificationViewModel(it) }
    private val types = listOf("announcement", "alert", "general")
    private var type = "announcement"
    private var busId: String? = null
    private var buses: List<Bus> = emptyList()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentSendNotificationBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        bindEvents(vm)
        savedInstanceState?.let { type = it.getString("type", type); busId = it.getString("bus") }
        val typeLabels = listOf(getString(R.string.type_announcement), getString(R.string.type_alert), getString(R.string.type_general))
        b.type.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, typeLabels))
        b.type.setText(typeLabels[types.indexOf(type)], false)
        b.type.setOnItemClickListener { _, _, pos, _ -> type = types[pos] }
        listOf(
            Triple(R.string.tpl_delay, R.string.tpl_delay_title, R.string.tpl_delay_msg),
            Triple(R.string.tpl_route_change, R.string.tpl_route_title, R.string.tpl_route_msg),
            Triple(R.string.tpl_approaching, R.string.tpl_approaching_title, R.string.tpl_approaching_msg),
        ).forEach { (label, title, msg) ->
            b.templates.addView(Chip(requireContext()).apply {
                text = getString(label); isCheckable = false
                setOnClickListener { b.title.setText(title); b.message.setText(msg); if (label == R.string.tpl_delay) setType("alert") }
            })
        }
        b.title.doAfterTextChanged { b.error.isVisible = false }
        b.message.doAfterTextChanged { b.error.isVisible = false }
        collectWhileStarted(data.buses) { ui ->
            buses = ui.dataOrNull.orEmpty()
            val labels = listOf(getString(R.string.all_buses)) + buses.map { it.label }
            b.bus.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, labels))
            b.bus.setText(buses.firstOrNull { it.id == busId }?.label ?: labels[0], false)
        }
        b.bus.setOnItemClickListener { _, _, pos, _ -> busId = if (pos == 0) null else buses[pos - 1].id }
        collectWhileStarted(vm.busy) { b.progress.visibility = if (it) View.VISIBLE else View.INVISIBLE; b.send.isEnabled = !it }
        b.send.setOnClickListener { submit() }
    }

    private fun setType(t: String) {
        type = t
        val labels = listOf(getString(R.string.type_announcement), getString(R.string.type_alert), getString(R.string.type_general))
        b.type.setText(labels[types.indexOf(t)], false)
    }

    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); outState.putString("type", type); outState.putString("bus", busId) }

    private fun submit() {
        val title = b.title.text?.toString().orEmpty().trim()
        val msg = b.message.text?.toString().orEmpty().trim()
        val roles = listOfNotNull("student".takeIf { b.students.isChecked }, "driver".takeIf { b.drivers.isChecked })
        when {
            !Validators.isValidNotification(title, msg) -> { b.error.text = getString(R.string.error_notification); b.error.isVisible = true; return }
            roles.isEmpty() -> { b.error.text = getString(R.string.error_audience); b.error.isVisible = true; return }
        }
        requireContext().confirm(getString(R.string.nav_send_notification), getString(R.string.send_confirm) + "\n\n" + title, getString(R.string.send)) {
            vm.send(title, msg, type, roles, busId)
        }
    }

    override fun onDestroyView() { super.onDestroyView(); _b = null }
}

// ------------------------------------------------------------------------------------------- SOS

class SosActionsViewModel(c: AppContainer) : ActionViewModel(c) {
    private val uid get() = c.session.granted?.profile?.uid.orEmpty()
    fun acknowledge(a: SosAlert) = action(R.string.sos_acknowledged) { c.sosRepository.acknowledge(a, uid) }
    fun resolve(a: SosAlert, note: String) = action(R.string.sos_resolved) { c.sosRepository.resolve(a, uid, note) }
}

class SosFragment : Fragment() {
    private var _b: FragmentListBinding? = null
    private val b get() = _b!!
    private val data by departmentData()
    private val filter = MutableStateFlow(0)

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentListBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val screen = ListScreen(b) { findNavController().navigate(R.id.sos_detail, bundleOf("alertId" to it.id)) }
        screen.chips(listOf(getString(R.string.filter_open), getString(R.string.filter_resolved), getString(R.string.all)), filter.value) { filter.value = it }
        collectWhileStarted(combine(data.sos, data.buses, filter) { s, bu, f -> Triple(s, bu, f) }) { (ui, busesUi, f) ->
            val buses = busesUi.dataOrNull.orEmpty().associateBy { it.id }
            val rows: UiState<List<Row>> = when (ui) {
                is UiState.Success -> UiState.Success(ui.data.filter { when (f) { 0 -> Dept.isOpenSos(it); 1 -> !Dept.isOpenSos(it); else -> true } }.map { a ->
                    Row(a.id, a.driverName ?: getString(R.string.label_driver), listOfNotNull(a.busId?.let { buses[it]?.label ?: it }, a.message).joinToString(" · "),
                        Formatters.dateTime(requireContext(), a.createdAt), Formatters.statusLabel(a.status),
                        Formatters.statusColor(requireContext(), if (a.status == "active") "sos" else a.status), R.drawable.ic_sos)
                })
                is UiState.Error -> ui
                UiState.Loading -> UiState.Loading
            }
            screen.render(rows, getString(R.string.no_sos), getString(R.string.no_sos_message), data::retry)
        }
    }

    override fun onDestroyView() { super.onDestroyView(); _b = null }
}

class SosDetailFragment : Fragment() {
    private var _b: FragmentDetailBinding? = null
    private val b get() = _b!!
    private val data by departmentData()
    private val vm by appViewModels { SosActionsViewModel(it) }
    private val alertId get() = requireArguments().getString("alertId").orEmpty()
    private var map: GoogleMap? = null
    private var pinned: LatLng? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentDetailBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val screen = DetailScreen(b)
        bindEvents(vm) {}
        collectWhileStarted(combine(data.sos, data.buses, vm.busy) { s, bu, busy -> Triple(s, bu, busy) }) { (ui, busesUi, busy) ->
            when (ui) {
                UiState.Loading -> screen.state.loading()
                is UiState.Error -> screen.state.error(ErrorMessages.of(requireContext(), ui.cause), data::retry)
                is UiState.Success -> {
                    val a = ui.data.firstOrNull { it.id == alertId }
                    if (a == null) { screen.state.empty(getString(R.string.error_not_found)); return@collectWhileStarted }
                    screen.state.hide()
                    val bus = busesUi.dataOrNull?.firstOrNull { it.id == a.busId }
                    screen.header(getString(R.string.sos) + " · " + (a.driverName ?: getString(R.string.label_driver)), bus?.label, Formatters.statusLabel(a.status),
                        Formatters.statusColor(requireContext(), if (a.status == "active") "sos" else a.status))
                    screen.fields(
                        listOf(
                            getString(R.string.label_message) to a.message,
                            getString(R.string.label_bus) to (bus?.label ?: a.busId),
                            getString(R.string.label_driver_phone) to bus?.driverPhone?.takeIf { bus.driverId == a.driverId },
                            getString(R.string.label_raised) to Formatters.dateTime(requireContext(), a.createdAt),
                            getString(R.string.label_location) to if (a.latitude != null && a.longitude != null) String.format(Locale.US, "%.5f, %.5f", a.latitude, a.longitude) else null,
                            getString(R.string.acknowledge) to a.acknowledgedAt?.let { Formatters.dateTime(requireContext(), it) },
                            getString(R.string.resolve) to a.resolvedAt?.let { Formatters.dateTime(requireContext(), it) },
                            getString(R.string.label_resolution) to a.resolutionNote,
                        ),
                    )
                    screen.actions {
                        if (a.status == "active") button(getString(R.string.acknowledge), ActionsBuilder.Style.PRIMARY, R.drawable.ic_check, enabled = !busy) { vm.acknowledge(a) }
                        if (a.status != "resolved") button(getString(R.string.resolve), ActionsBuilder.Style.SECONDARY, R.drawable.ic_check, enabled = !busy) {
                            inputDialog(getString(R.string.resolve), getString(R.string.resolve_note_hint), positive = getString(R.string.resolve), required = true) { vm.resolve(a, it) }
                        }
                        bus?.driverPhone?.takeIf { bus.driverId == a.driverId }?.let { p -> button(getString(R.string.call), icon = R.drawable.ic_phone) { dial(p) } }
                        if (a.latitude != null && a.longitude != null) button(getString(R.string.open_in_maps), icon = R.drawable.ic_place) { openInMaps(a.latitude, a.longitude, getString(R.string.sos)) }
                        a.tripId?.let { t -> button(getString(R.string.trip_details), icon = R.drawable.ic_route) { findNavController().navigate(R.id.trip_detail, TripArgs.detail(t)) } }
                    }
                    screen.section(null, emptyList(), null)
                    if (a.latitude != null && a.longitude != null) pin(LatLng(a.latitude, a.longitude))
                }
            }
        }
    }

    private fun pin(p: LatLng) {
        if (pinned == p) return
        pinned = p
        if (!b.mapBox.isVisible) {
            b.mapBox.isVisible = true
            MapSupport.attach(this, b.map) { m -> map = m; drawPin() }
        } else drawPin()
    }

    private fun drawPin() {
        val m = map ?: return
        val p = pinned ?: return
        m.clear()
        m.addMarker(MarkerOptions().position(p).title(getString(R.string.sos)).icon(MapSupport.stopIcon(requireContext(), true)))
        MapSupport.fit(m, listOf(p), 0)
    }

    override fun onDestroyView() { map = null; pinned = null; super.onDestroyView(); _b = null }
}

