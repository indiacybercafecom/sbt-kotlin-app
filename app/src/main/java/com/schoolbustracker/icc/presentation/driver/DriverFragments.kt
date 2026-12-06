package com.schoolbustracker.icc.presentation.driver

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.findNavController
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.MarkerOptions
import com.google.android.gms.maps.model.PolylineOptions
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.schoolbustracker.icc.R
import com.schoolbustracker.icc.databinding.DialogTextInputBinding
import com.schoolbustracker.icc.databinding.FragmentActiveTripBinding
import com.schoolbustracker.icc.databinding.FragmentDriverHomeBinding
import com.schoolbustracker.icc.databinding.ItemFieldBinding
import com.schoolbustracker.icc.domain.logic.GeoMath
import com.schoolbustracker.icc.domain.models.BusRoute
import com.schoolbustracker.icc.domain.models.Role
import com.schoolbustracker.icc.domain.models.TripStatus
import com.schoolbustracker.icc.maps.MapSupport
import com.schoolbustracker.icc.maps.MarkerAnimator
import com.schoolbustracker.icc.maps.toLatLng
import com.schoolbustracker.icc.notifications.DeepLink
import com.schoolbustracker.icc.presentation.common.RoleActivity
import com.schoolbustracker.icc.presentation.common.StateView
import com.schoolbustracker.icc.presentation.common.bindEvents
import com.schoolbustracker.icc.presentation.common.collectWhileStarted
import com.schoolbustracker.icc.presentation.common.confirm
import com.schoolbustracker.icc.presentation.common.Formatters
import com.schoolbustracker.icc.presentation.common.snack
import com.schoolbustracker.icc.presentation.profile.ActiveTripHost
import com.schoolbustracker.icc.services.TrackingSnapshot
import com.schoolbustracker.icc.services.UploadStatus
import com.schoolbustracker.icc.utils.ErrorMessages
import com.schoolbustracker.icc.utils.UiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.Lifecycle

// ------------------------------------------------------------------------------------------- permission + start flow

/**
 * Start / resume flow with Play-policy-compliant permissions: prominent disclosure → foreground location →
 * location services check → (optional) notification permission → trip type → start. Background location is
 * offered afterwards with its own explanation and is never required to drive.
 */
class TripStarter(private val fragment: Fragment, private val vm: () -> DriverViewModel) {
    private var pending: (() -> Unit)? = null

    private val foreground = fragment.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res[Manifest.permission.ACCESS_FINE_LOCATION] == true || res[Manifest.permission.ACCESS_COARSE_LOCATION] == true) continueAfterLocation()
        else fragment.denied()
    }
    private val notifications = fragment.registerForActivityResult(ActivityResultContracts.RequestPermission()) { pending?.invoke(); pending = null }
    private val background = fragment.registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val ctx get() = fragment.requireContext()

    fun start() = withPermissions { chooseTripType { vm().start(ctx.applicationContext, it) } }
    fun resume() = withPermissions { vm().resume(ctx.applicationContext) }

    private var next: (() -> Unit)? = null

    private fun withPermissions(then: () -> Unit) {
        next = then
        if (hasFine()) { continueAfterLocation(); return }
        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.location_disclosure_title)
            .setMessage(R.string.location_disclosure_message)
            .setIcon(R.drawable.ic_place)
            .setNegativeButton(R.string.not_now, null)
            .setPositiveButton(R.string.location_disclosure_continue) { _, _ ->
                foreground.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
            .show()
    }

    private fun continueAfterLocation() {
        val lm = ctx.getSystemService(LocationManager::class.java)
        val enabled = lm == null || (Build.VERSION.SDK_INT >= 28 && lm.isLocationEnabled) ||
            (Build.VERSION.SDK_INT < 28 && (lm.isProviderEnabled(LocationManager.GPS_PROVIDER) || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)))
        if (!enabled) {
            MaterialAlertDialogBuilder(ctx).setMessage(R.string.location_services_off)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.open_settings) { _, _ -> runCatching { fragment.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) } }
                .show()
            return
        }
        val go = { next?.invoke(); next = null; offerBackgroundOnce() }
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            pending = go
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else go()
    }

    private fun chooseTripType(onType: (String) -> Unit) {
        val types = listOf("pickup", "drop", "other")
        val labels = arrayOf(ctx.getString(R.string.trip_pickup), ctx.getString(R.string.trip_drop), ctx.getString(R.string.trip_other))
        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.trip_choose_type)
            .setItems(labels) { _, which -> onType(types[which]) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun offerBackgroundOnce() {
        if (Build.VERSION.SDK_INT < 29) return
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED) return
        val prefs = ctx.getSharedPreferences("sbt_ui", android.content.Context.MODE_PRIVATE)
        if (prefs.getBoolean("asked_background", false)) return
        prefs.edit { putBoolean("asked_background", true) }
        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.background_location_title)
            .setMessage(R.string.background_location_message)
            .setNegativeButton(R.string.not_now, null)
            .setPositiveButton(R.string.open_settings) { _, _ -> background.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }
            .show()
    }

    private fun hasFine() = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun Fragment.denied() {
        MaterialAlertDialogBuilder(requireContext()).setMessage(R.string.location_permission_denied)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.open_settings) { _, _ ->
                runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", requireContext().packageName, null))) }
            }.show()
    }
}

/** SOS with a deliberate two-step interaction (confirm + optional message) to avoid accidental triggers. */
fun Fragment.confirmSos(vm: DriverViewModel) {
    val d = DialogTextInputBinding.inflate(layoutInflater)
    d.inputLayout.hint = getString(R.string.sos_message_hint)
    val dialog = MaterialAlertDialogBuilder(requireContext())
        .setTitle(R.string.sos_confirm_title)
        .setMessage(R.string.sos_confirm_message)
        .setIcon(R.drawable.ic_sos)
        .setView(d.root)
        .setNegativeButton(R.string.cancel, null)
        .setPositiveButton(R.string.sos_send) { _, _ ->
            snack(R.string.sos_sending)
            vm.sos(requireContext().applicationContext, d.input.text?.toString().orEmpty())
        }
        .show()
    dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)?.setTextColor(requireContext().getColor(R.color.sbt_danger))
}

fun Fragment.uploadText(t: TrackingSnapshot): String = when (t.status) {
    UploadStatus.IDLE -> getString(R.string.upload_idle)
    UploadStatus.WAITING_FOR_GPS -> getString(R.string.upload_waiting)
    UploadStatus.UPLOADING -> getString(R.string.upload_uploading)
    UploadStatus.LIVE -> getString(R.string.upload_live)
    UploadStatus.POOR_GPS -> t.lastAccuracyM?.let { getString(R.string.upload_poor_gps, it.toInt().toString()) } ?: getString(R.string.upload_poor_gps_plain)
    UploadStatus.LOCATION_UNAVAILABLE -> getString(R.string.upload_unavailable)
    UploadStatus.OFFLINE_QUEUED -> getString(R.string.upload_offline)
    UploadStatus.UPLOAD_DENIED -> getString(R.string.upload_denied)
    UploadStatus.PERMISSION_MISSING -> getString(R.string.upload_permission)
    UploadStatus.STOPPED -> getString(R.string.upload_stopped)
}

fun Fragment.uploadColor(s: UploadStatus): Int = requireContext().getColor(
    when (s) {
        UploadStatus.LIVE -> R.color.sbt_success
        UploadStatus.UPLOADING, UploadStatus.WAITING_FOR_GPS -> R.color.sbt_info
        UploadStatus.POOR_GPS, UploadStatus.OFFLINE_QUEUED, UploadStatus.LOCATION_UNAVAILABLE -> R.color.sbt_warning
        UploadStatus.UPLOAD_DENIED, UploadStatus.PERMISSION_MISSING -> R.color.sbt_danger
        UploadStatus.IDLE, UploadStatus.STOPPED -> R.color.sbt_text_secondary
    },
)

// ------------------------------------------------------------------------------------------- home

class DriverHomeFragment : Fragment() {
    private var _b: FragmentDriverHomeBinding? = null
    private val b get() = _b!!
    private val vm by driverViewModel()
    private val starter = TripStarter(this) { vm }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentDriverHomeBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val state = StateView(b.state)
        bindEvents(vm) {}
        b.sos.setOnClickListener { confirmSos(vm) }
        collectWhileStarted(vm.busy) { b.progress.visibility = if (it) View.VISIBLE else View.INVISIBLE; b.tripAction.isEnabled = !it }
        collectWhileStarted(combine(vm.assignment, vm.session, vm.tracking, vm.todayTrips) { a, s, t, today -> Quad4(a, s, t, today) }) { (ui, session, tracking, today) ->
            when (ui) {
                UiState.Loading -> { state.loading(); return@collectWhileStarted }
                is UiState.Error -> { state.error(ErrorMessages.of(requireContext(), ui.cause), vm::retry); return@collectWhileStarted }
                is UiState.Success -> state.hide()
            }
            val a = ui.data
            b.greeting.text = getString(R.string.hello_x, a.profile.displayName.substringBefore(' '))
            b.institution.text = a.institutionName
            val serverActive = today.firstOrNull { it.status == TripStatus.ACTIVE }
            val onTrip = session != null || serverActive != null
            b.status.text = getString(if (onTrip) R.string.status_on_trip else R.string.status_idle)
            b.status.setTextColor(Formatters.statusColor(requireContext(), if (onTrip) "live" else "offline"))

            b.fields.removeAllViews()
            listOf(
                getString(R.string.label_bus) to (a.bus?.let { listOfNotNull(it.label, it.registrationNumber.ifBlank { null }).joinToString(" · ") } ?: getString(R.string.no_bus_assigned)),
                getString(R.string.label_route) to (a.route?.let { it.name + " · " + getString(R.string.stops_count, it.stops.size) } ?: getString(R.string.not_assigned)),
                getString(R.string.label_today) to if (today.isEmpty()) getString(R.string.today_no_trips) else getString(R.string.today_trips, today.size, today.count { it.status == TripStatus.COMPLETED }),
            ).forEach { (l, v) ->
                val f = ItemFieldBinding.inflate(layoutInflater, b.fields, false)
                f.fieldLabel.text = l; f.fieldValue.text = v
                b.fields.addView(f.root)
            }

            val notice = when {
                a.fromCache -> getString(R.string.saved_data_note, Formatters.dateTime(requireContext(), a.cachedAt))
                a.bus == null -> getString(R.string.no_bus_assigned_message)
                a.route == null -> getString(R.string.no_route_assigned)
                a.bus.status != "active" -> getString(R.string.bus_inactive_block, Formatters.statusLabel(a.bus.status))
                session != null && !tracking.running -> getString(R.string.tracking_not_running)
                session == null && serverActive != null && serverActive.busId != a.bus.id -> getString(R.string.duplicate_trip_block, serverActive.busNumber ?: serverActive.busId)
                else -> null
            }
            b.notice.isVisible = notice != null
            b.notice.text = notice

            when {
                session != null && tracking.running -> {
                    b.tripAction.setText(R.string.nav_trip); b.tripAction.setIconResource(R.drawable.ic_route)
                    b.tripAction.setOnClickListener { findNavController().navigate(R.id.driver_trip) }
                }
                session != null || (serverActive != null && serverActive.busId == a.bus?.id) -> {
                    b.tripAction.setText(R.string.resume_trip); b.tripAction.setIconResource(R.drawable.ic_play)
                    b.tripAction.setOnClickListener { if (session != null) starter.resume() else starter.start() }
                }
                else -> {
                    b.tripAction.setText(R.string.start_trip); b.tripAction.setIconResource(R.drawable.ic_play)
                    b.tripAction.setOnClickListener { starter.start() }
                }
            }
            val canStart = a.bus != null && a.route != null && a.bus.status == "active" && !a.fromCache
            b.tripAction.isEnabled = !vm.busy.value && (session != null || canStart)
            b.sync.text = tracking.lastUploadAt?.let { getString(R.string.label_last_sync) + ": " + Formatters.relative(it) }
                ?: if (session != null) uploadText(tracking) else null
        }
    }

    override fun onResume() { super.onResume(); vm.refreshSession() }
    override fun onDestroyView() { super.onDestroyView(); _b = null }
}

data class Quad4<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

// ------------------------------------------------------------------------------------------- active trip

class ActiveTripFragment : Fragment() {
    private var _b: FragmentActiveTripBinding? = null
    private val b get() = _b!!
    private val vm by driverViewModel()
    private val starter = TripStarter(this) { vm }
    private var map: GoogleMap? = null
    private var busMarker: Marker? = null
    private val animator = MarkerAnimator()
    private var routeDrawn: BusRoute? = null
    private var follow = true

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentActiveTripBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val state = StateView(b.state)
        bindEvents(vm) {}
        MapSupport.attach(this, b.map) { m ->
            map = m
            m.setOnCameraMoveStartedListener { reason -> if (reason == GoogleMap.OnCameraMoveStartedListener.REASON_GESTURE) follow = false }
            redraw()
        }
        b.recenter.setOnClickListener { follow = true; redraw(force = true) }
        b.end.setOnClickListener { confirmEnd() }
        b.sos.setOnClickListener { confirmSos(vm) }
        b.resume.setOnClickListener { starter.resume() }
        collectWhileStarted(vm.busy) { b.progress.visibility = if (it) View.VISIBLE else View.INVISIBLE; b.end.isEnabled = !it; b.resume.isEnabled = !it }
        collectWhileStarted(combine(vm.session, vm.tracking, vm.assignment) { s, t, a -> Triple(s, t, a) }) { (session, t, a) ->
            if (session == null) {
                state.empty(getString(R.string.no_active_trip), getString(R.string.no_active_trip_message), getString(R.string.nav_home)) { findNavController().navigate(R.id.driver_home) }
                return@collectWhileStarted
            }
            state.hide()
            b.tripTitle.text = listOfNotNull(session.busLabel, session.routeName).joinToString(" · ")
            b.uploadStatus.text = if (!t.running) getString(R.string.tracking_not_running) else uploadText(t)
            b.uploadDot.backgroundTintList = ColorStateList.valueOf(uploadColor(if (t.running) t.status else UploadStatus.STOPPED))
            b.resume.isVisible = !t.running
            b.lastUpload.text = listOfNotNull(
                t.lastUploadAt?.let { getString(R.string.last_upload_x, Formatters.relative(it)) },
                t.lastAccuracyM?.let { getString(R.string.label_accuracy) + " ±" + it.toInt() + " m" },
            ).joinToString(" · ")
            updateStats(session.startedAt, maxOf(t.distanceMeters, session.distanceMeters))
            redraw()
        }
        // Elapsed time ticks once a minute; no polling of location.
        // Only while visible (STARTED): the ticker used to keep running in the background.
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) { delay(30_000); vm.session.value?.let { updateStats(it.startedAt, maxOf(vm.tracking.value.distanceMeters, it.distanceMeters)) } }
            }
        }
        if (savedInstanceState == null && arguments?.getBoolean(DeepLink.EXTRA_CONFIRM_END_TRIP) == true) b.root.post { if (_b != null) confirmEnd() }
    }

    private fun updateStats(startedAt: Long, meters: Double) {
        if (_b == null) return
        b.tripStats.text = getString(R.string.trip_elapsed, Formatters.duration(requireContext(), startedAt, System.currentTimeMillis()), Formatters.distance(meters))
    }

    private fun confirmEnd() {
        if (vm.session.value == null) return
        requireContext().confirm(getString(R.string.end_trip_confirm_title), getString(R.string.end_trip_confirm_message), getString(R.string.end_trip), true) {
            vm.end(requireContext().applicationContext)
        }
    }

    private fun redraw(force: Boolean = false) {
        val m = map ?: return
        val route = vm.assignment.value.dataOrNull?.route
        if (route != null && route != routeDrawn) {
            routeDrawn = route
            m.clear(); busMarker = null
            val stops = route.stops.sortedBy { it.order }.filter { GeoMath.isValid(it.latitude, it.longitude) }
            if (stops.size >= 2) m.addPolyline(PolylineOptions().addAll(stops.map { it.point.toLatLng() }).width(10f).color(requireContext().getColor(R.color.sbt_border)))
            stops.forEachIndexed { i, s -> m.addMarker(MarkerOptions().position(s.point.toLatLng()).title("${i + 1}. ${s.name}").icon(MapSupport.stopIcon(requireContext(), false))) }
            if (vm.tracking.value.lastFix == null) MapSupport.fit(m, stops.map { it.point.toLatLng() }, 100)
        }
        val fix = vm.tracking.value.lastFix?.point ?: vm.session.value?.lastPoint ?: return
        val pos = LatLng(fix.latitude, fix.longitude)
        val mk = busMarker
        if (mk == null) {
            busMarker = m.addMarker(MarkerOptions().position(pos).anchor(0.5f, 0.5f).icon(MapSupport.busIcon(requireContext())))
            m.moveCamera(CameraUpdateFactory.newLatLngZoom(pos, 16f))
        } else animator.animateTo(mk, pos)
        if (follow || force) m.animateCamera(CameraUpdateFactory.newLatLng(pos))
    }

    override fun onResume() { super.onResume(); vm.refreshSession() }
    override fun onDestroyView() { animator.cancelAll(); map = null; busMarker = null; routeDrawn = null; super.onDestroyView(); _b = null }
}

// ------------------------------------------------------------------------------------------- activity

class DriverActivity : RoleActivity(), ActiveTripHost {
    override val role = Role.DRIVER
    override val graph = R.navigation.nav_driver
    override val menu = R.menu.menu_driver
    override val topLevel = setOf(R.id.driver_home, R.id.driver_trip, R.id.trips, R.id.notifications, R.id.profile)

    override fun openActiveTrip() = open(R.id.driver_trip)

    override fun handleDeepLink(extras: Bundle) {
        when {
            extras.getBoolean(DeepLink.EXTRA_CONFIRM_END_TRIP) -> open(R.id.driver_trip, bundleOf(DeepLink.EXTRA_CONFIRM_END_TRIP to true))
            extras.getBoolean(DeepLink.EXTRA_OPEN_TRIP) -> open(R.id.driver_trip)
            else -> when (DeepLink.targetFor(extras.getString(DeepLink.KEY_TYPE))) {
                DeepLink.Target.TRIP -> extras.getString(DeepLink.KEY_TRIP_ID)?.let { open(R.id.trip_detail, bundleOf("tripId" to it)) } ?: open(R.id.trips)
                DeepLink.Target.HOME -> open(R.id.driver_home)
                DeepLink.Target.NOTIFICATIONS, DeepLink.Target.SOS, DeepLink.Target.REGISTRATIONS -> open(R.id.notifications)
                null -> Unit
            }
        }
    }
}

