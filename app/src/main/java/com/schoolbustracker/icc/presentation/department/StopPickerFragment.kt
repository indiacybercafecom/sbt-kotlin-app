package com.schoolbustracker.icc.presentation.department

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.location.LocationManagerCompat
import androidx.core.os.bundleOf
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.setFragmentResult
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.MarkerOptions
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.schoolbustracker.icc.R
import com.schoolbustracker.icc.databinding.FragmentStopPickerBinding
import com.schoolbustracker.icc.domain.logic.GeoMath
import com.schoolbustracker.icc.domain.models.LatLngPoint
import com.schoolbustracker.icc.maps.MapSupport
import com.schoolbustracker.icc.maps.StopGeocoder
import com.schoolbustracker.icc.presentation.common.RoleActivity
import com.schoolbustracker.icc.presentation.common.Row
import com.schoolbustracker.icc.presentation.common.RowAdapter
import com.schoolbustracker.icc.presentation.common.snack
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Full-screen stop picker used by the route editor's add / edit stop flow.
 *
 * Placement: "Tap to place" drops (and moves the camera to) a draggable marker; "Move map" keeps a fixed centre pin
 * and takes the camera target when the camera settles. Search and reverse geocoding use the on-device
 * [StopGeocoder] (android.location.Geocoder), never the Geocoding / Places web APIs. The result goes back through the
 * unchanged fragment-result contract ("index", "name", "lat", "lng"), so the stored stop schema
 * ({name, latitude, longitude, order}) is untouched; the resolved address is only shown and offered as a name.
 */
class StopPickerFragment : Fragment() {
    private var _b: FragmentStopPickerBinding? = null
    private val b get() = _b!!
    private var map: GoogleMap? = null
    private var marker: Marker? = null
    private var point: LatLng? = null
    private var centerMode = false
    private var resolved: StopGeocoder.Place? = null
    private var reverseJob: Job? = null
    private var searchJob: Job? = null
    private var locationToken: CancellationTokenSource? = null
    private var sheet: BottomSheetBehavior<View>? = null
    private var sheetPeek = 0
    private lateinit var geocoder: StopGeocoder
    private val results = RowAdapter { row -> (row.key as? StopGeocoder.Place)?.let(::choosePlace) }

    private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (_b == null) return@registerForActivityResult
        if (grants.values.any { it }) { enableMyLocationLayer(); goToMyLocation() }
        else if (!shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)) showPermanentlyDenied()
        else snack(R.string.location_denied_picker)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentStopPickerBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val args = requireArguments()
        geocoder = StopGeocoder(requireContext())
        (activity as? RoleActivity)?.setToolbarVisible(false)
        b.sheetTitle.setText(if (args.getInt("index", -1) >= 0) R.string.edit_stop else R.string.add_stop)
        if (savedInstanceState == null) b.name.setText(args.getString("name").orEmpty())
        if (args.getBoolean("hasPoint")) point = LatLng(args.getDouble("lat"), args.getDouble("lng"))
        savedInstanceState?.let {
            if (it.containsKey("plat")) point = LatLng(it.getDouble("plat"), it.getDouble("plng"))
            centerMode = it.getBoolean("center", false)
        }
        b.name.doAfterTextChanged { b.nameLayout.error = null }

        setupSheet()
        setupSearch()
        setupMode()
        b.back.setOnClickListener { findNavController().navigateUp() }
        b.cancel.setOnClickListener { findNavController().navigateUp() }
        b.done.setOnClickListener { confirm() }
        b.myLocation.setOnClickListener { onMyLocationClicked() }
        b.useAddressName.setOnClickListener { resolved?.let { b.name.setText(it.title); b.name.setSelection(b.name.length()) } }
        showPoint(point)

        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val s = sheet
                when {
                    b.resultsCard.isVisible -> hideResults()
                    s != null && s.state == BottomSheetBehavior.STATE_EXPANDED -> s.state = BottomSheetBehavior.STATE_COLLAPSED
                    else -> { isEnabled = false; findNavController().navigateUp() }
                }
            }
        })

        MapSupport.attach(this, b.map) { m ->
            map = m
            m.uiSettings.isMyLocationButtonEnabled = false
            updateMapPadding()
            if (hasLocationPermission()) enableMyLocationLayer()
            val start = point ?: if (args.getBoolean("hasRef")) LatLng(args.getDouble("lat"), args.getDouble("lng")) else null
            if (start != null) m.moveCamera(CameraUpdateFactory.newLatLngZoom(start, 16f))
            else m.moveCamera(CameraUpdateFactory.newLatLngZoom(DEFAULT_CENTER, DEFAULT_ZOOM))
            m.setOnMapClickListener { if (!centerMode) { hideResults(); place(it, moveCamera = true) } }
            m.setOnMarkerDragListener(object : GoogleMap.OnMarkerDragListener {
                override fun onMarkerDragStart(mk: Marker) = Unit
                override fun onMarkerDrag(mk: Marker) = Unit
                override fun onMarkerDragEnd(mk: Marker) { place(mk.position, moveCamera = false) }
            })
            m.setOnCameraIdleListener { if (centerMode) place(m.cameraPosition.target, moveCamera = false) }
            applyMode()
            if (start == null && hasLocationPermission()) goToMyLocation()
        }
    }

    // ------------------------------------------------------------------------------------------- sheet

    private fun setupSheet() {
        val behavior = BottomSheetBehavior.from<View>(b.sheet)
        sheet = behavior
        behavior.isFitToContents = true
        behavior.isHideable = false
        // Collapsed shows: handle, title, address, name and the Cancel / Confirm buttons. Expanded adds the details.
        b.sheet.doOnLayout {
            sheetPeek = b.buttons.bottom + b.sheet.paddingBottom
            behavior.peekHeight = sheetPeek
            updateMapPadding()
        }
        behavior.addBottomSheetCallback(object : BottomSheetBehavior.BottomSheetCallback() {
            override fun onStateChanged(v: View, newState: Int) = Unit
            override fun onSlide(v: View, slideOffset: Float) = Unit
        })
        b.name.setOnFocusChangeListener { _, has -> if (has) behavior.state = BottomSheetBehavior.STATE_EXPANDED }
        b.name.setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_DONE) { hideKeyboard(); confirm(); true } else false }
    }

    /** Keeps the Google logo / camera centre above the collapsed sheet, so the centre pin matches the camera target. */
    private fun updateMapPadding() {
        if (_b == null || sheetPeek == 0) return
        val top = b.topBar.height
        map?.setPadding(0, top, 0, sheetPeek)
        // Camera target = centre of the padded area; ic_place's tip sits at 22/24 of the icon height.
        b.centerPin.translationY = (top - sheetPeek) / 2f - b.centerPin.height * (22f / 24f - 0.5f)
    }

    // ------------------------------------------------------------------------------------------- search

    private fun setupSearch() {
        b.results.layoutManager = LinearLayoutManager(requireContext())
        b.results.adapter = results
        b.search.setOnEditorActionListener { _, id, ev ->
            if (id == EditorInfo.IME_ACTION_SEARCH || (ev?.keyCode == KeyEvent.KEYCODE_ENTER && ev.action == KeyEvent.ACTION_DOWN)) { runSearch(); true } else false
        }
        b.searchAction.setOnClickListener { runSearch() }
        b.search.doAfterTextChanged { if (it.isNullOrBlank()) hideResults() }
    }

    private fun runSearch() {
        val q = b.search.text?.toString().orEmpty().trim()
        if (q.length < 2) { showResultsMessage(getString(R.string.search_too_short)); return }
        hideKeyboard()
        searchJob?.cancel()
        val near = map?.cameraPosition?.target?.takeIf { (map?.cameraPosition?.zoom ?: 0f) >= 8f }?.let { it.latitude to it.longitude }
        b.searchProgress.isVisible = true
        searchJob = viewLifecycleOwner.lifecycleScope.launch {
            val r = geocoder.search(q, near)
            if (_b == null) return@launch
            b.searchProgress.isVisible = false
            when (r) {
                is StopGeocoder.GeoResult.Found -> {
                    b.resultsCard.isVisible = true
                    b.resultsMessage.isVisible = false
                    b.results.isVisible = true
                    results.submitList(r.places.mapIndexed { i, p ->
                        Row("p$i", p.title, p.address.takeIf { it != p.title }, String.format(Locale.US, "%.5f, %.5f", p.latitude, p.longitude), icon = R.drawable.ic_place, key = p)
                    })
                    if (r.places.size == 1) choosePlace(r.places.first())
                }
                StopGeocoder.GeoResult.NoResults -> showResultsMessage(getString(R.string.geocoder_no_results, q))
                StopGeocoder.GeoResult.Unavailable -> showResultsMessage(getString(R.string.geocoder_unavailable))
                is StopGeocoder.GeoResult.Failed -> showResultsMessage(getString(R.string.geocoder_failed))
            }
        }
    }

    private fun showResultsMessage(text: String) {
        b.resultsCard.isVisible = true
        b.results.isVisible = false
        results.submitList(emptyList())
        b.resultsMessage.isVisible = true
        b.resultsMessage.text = text
    }

    private fun hideResults() { b.resultsCard.isVisible = false; results.submitList(emptyList()) }

    private fun choosePlace(p: StopGeocoder.Place) {
        hideResults()
        val ll = LatLng(p.latitude, p.longitude)
        resolved = p
        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(ll, 17f))
        place(ll, moveCamera = false, knownPlace = p)
    }

    // ------------------------------------------------------------------------------------------- placement

    private fun setupMode() {
        b.mode.check(if (centerMode) R.id.mode_drag else R.id.mode_tap)
        b.mode.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            centerMode = id == R.id.mode_drag
            applyMode()
        }
    }

    private fun applyMode() {
        if (_b == null) return
        b.centerPin.isVisible = centerMode
        b.modeHint.setText(if (centerMode) R.string.stop_mode_drag_hint else R.string.stop_mode_tap_hint)
        val m = map ?: return
        if (centerMode) {
            marker?.remove(); marker = null
            // Bring the current point under the pin so switching modes never moves the stop by itself.
            point?.let { m.animateCamera(CameraUpdateFactory.newLatLng(it)) } ?: place(m.cameraPosition.target, moveCamera = false)
        } else point?.let { place(it, moveCamera = false) }
    }

    private fun place(p: LatLng, moveCamera: Boolean, knownPlace: StopGeocoder.Place? = null) {
        if (_b == null || !GeoMath.isValid(p.latitude, p.longitude)) return
        val changed = point?.let { GeoMath.distanceMeters(LatLngPoint(it.latitude, it.longitude), LatLngPoint(p.latitude, p.longitude)) > 1.0 } ?: true
        point = p
        val m = map
        if (m != null && !centerMode) {
            val mk = marker
            if (mk == null) marker = m.addMarker(MarkerOptions().position(p).draggable(true).icon(MapSupport.stopIcon(requireContext(), true)))
            else mk.position = p
            if (moveCamera) m.animateCamera(CameraUpdateFactory.newLatLng(p))
        }
        showPoint(p)
        if (knownPlace != null) { showAddress(knownPlace); return }
        if (changed || resolved == null) reverseGeocode(p)
    }

    private fun showPoint(p: LatLng?) {
        if (p == null) { b.coords.text = ""; return }
        b.coords.text = String.format(Locale.US, "%.6f, %.6f", p.latitude, p.longitude)
        if (resolved == null) b.address.text = b.coords.text
    }

    private fun reverseGeocode(p: LatLng) {
        reverseJob?.cancel()
        resolved = null
        b.useAddressName.isVisible = false
        if (!geocoder.isAvailable) { b.address.setText(R.string.address_unavailable); b.addressFull.text = ""; return }
        b.address.setText(R.string.address_looking_up)
        reverseJob = viewLifecycleOwner.lifecycleScope.launch {
            val place = geocoder.reverse(p.latitude, p.longitude)
            if (_b == null || point != p) return@launch
            if (place == null) { b.address.setText(R.string.address_unavailable); b.addressFull.text = ""; return@launch }
            showAddress(place)
        }
    }

    private fun showAddress(place: StopGeocoder.Place) {
        resolved = place
        b.address.text = place.address.ifBlank { place.title }
        b.addressFull.text = place.address
        b.useAddressName.text = getString(R.string.use_address_as_name, place.title)
        b.useAddressName.isVisible = place.title.isNotBlank()
        // Pre-fill only an empty name; never overwrite what the admin typed.
        if (b.name.text.isNullOrBlank() && place.title.isNotBlank()) b.name.setText(place.title)
    }

    private fun confirm() {
        val name = b.name.text?.toString().orEmpty().trim()
        val p = point
        if (p == null || !GeoMath.isValid(p.latitude, p.longitude)) { snack(R.string.error_stop_location); return }
        if (name.isEmpty()) {
            b.nameLayout.error = getString(R.string.error_stop_name)
            sheet?.state = BottomSheetBehavior.STATE_EXPANDED
            b.name.requestFocus()
            return
        }
        hideKeyboard()
        setFragmentResult(RESULT, bundleOf("index" to requireArguments().getInt("index", -1), "name" to name, "lat" to p.latitude, "lng" to p.longitude))
        findNavController().navigateUp()
    }

    // ------------------------------------------------------------------------------------------- my location

    private fun hasLocationPermission() =
        ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun onMyLocationClicked() {
        val prefs = requireContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        when {
            hasLocationPermission() -> goToMyLocation()
            shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION) ->
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.location_rationale_title)
                    .setMessage(R.string.location_rationale_message)
                    .setNegativeButton(R.string.not_now, null)
                    .setPositiveButton(R.string.location_disclosure_continue) { _, _ -> requestLocation() }
                    .show()
            // Asked before and the system no longer shows a rationale: the user chose "Don't ask again".
            prefs.getBoolean(KEY_ASKED, false) -> showPermanentlyDenied()
            else -> requestLocation()
        }
    }

    private fun requestLocation() {
        requireContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean(KEY_ASKED, true) }
        locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    private fun showPermanentlyDenied() {
        val v = view ?: return
        Snackbar.make(v, R.string.location_permanently_denied, Snackbar.LENGTH_LONG)
            .setAction(R.string.open_settings) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", requireContext().packageName, null)))
            }.show()
    }

    @SuppressLint("MissingPermission")
    private fun enableMyLocationLayer() {
        if (hasLocationPermission()) runCatching { map?.isMyLocationEnabled = true }
    }

    @SuppressLint("MissingPermission")
    private fun goToMyLocation() {
        if (!hasLocationPermission() || _b == null) return
        val lm = requireContext().getSystemService(LocationManager::class.java)
        if (lm != null && !LocationManagerCompat.isLocationEnabled(lm)) {
            Snackbar.make(b.root, R.string.location_services_off, Snackbar.LENGTH_LONG)
                .setAction(R.string.turn_on) { startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }.show()
            return
        }
        locationToken?.cancel()
        val token = CancellationTokenSource().also { locationToken = it }
        b.myLocation.isEnabled = false
        LocationServices.getFusedLocationProviderClient(requireContext())
            .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, token.token)
            .addOnCompleteListener { task ->
                if (_b == null) return@addOnCompleteListener
                b.myLocation.isEnabled = true
                val loc = if (task.isSuccessful) task.result else null
                if (loc == null) {
                    if (!task.isCanceled) { Log.w(TAG, "getCurrentLocation: ${task.exception?.message ?: "no fix"}"); snack(R.string.location_unavailable_now) }
                    return@addOnCompleteListener
                }
                val ll = LatLng(loc.latitude, loc.longitude)
                map?.animateCamera(CameraUpdateFactory.newLatLngZoom(ll, 17f))
                // In tap mode the location only moves the camera unless no stop is placed yet.
                if (!centerMode && point == null) place(ll, moveCamera = false)
            }
    }

    private fun hideKeyboard() {
        val v = view ?: return
        requireContext().getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(v.windowToken, 0)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        point?.let { outState.putDouble("plat", it.latitude); outState.putDouble("plng", it.longitude) }
        outState.putBoolean("center", centerMode)
    }

    override fun onDestroyView() {
        reverseJob?.cancel(); searchJob?.cancel()
        locationToken?.cancel(); locationToken = null
        (activity as? RoleActivity)?.setToolbarVisible(true)
        map = null; marker = null; sheet = null
        super.onDestroyView(); _b = null
    }

    companion object {
        const val RESULT = "stop_picker_result"
        private const val TAG = "SBT-StopPicker"
        private const val PREFS = "sbt_ui"
        private const val KEY_ASKED = "asked_location_picker"
        /** India (the platform's market) when there is no stop, reference stop or location yet. */
        private val DEFAULT_CENTER = LatLng(22.9734, 78.6569)
        private const val DEFAULT_ZOOM = 4.5f
    }
}
