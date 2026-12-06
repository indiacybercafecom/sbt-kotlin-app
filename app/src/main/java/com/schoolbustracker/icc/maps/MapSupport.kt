package com.schoolbustracker.icc.maps

import android.animation.ValueAnimator
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.animation.LinearInterpolator
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.SupportMapFragment
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.MapStyleOptions
import com.google.android.gms.maps.model.Marker
import com.schoolbustracker.icc.BuildConfig
import com.schoolbustracker.icc.R
import com.schoolbustracker.icc.databinding.ViewMapBinding
import com.schoolbustracker.icc.di.appContainer
import com.schoolbustracker.icc.domain.logic.MapLoadPhase
import com.schoolbustracker.icc.domain.logic.MapLoadPolicy
import com.schoolbustracker.icc.domain.models.LatLngPoint
import kotlinx.coroutines.launch

fun LatLngPoint.toLatLng() = LatLng(latitude, longitude)

object MapSupport {
    internal const val TAG = "SBT-Maps"

    /**
     * Attaches the map inside a `view_map` include with loading / slow / error / retry states and the dark style in
     * dark mode. [onReady] receives the map once per map instance; the caller then only moves markers (no redraws).
     *
     * Everything is bound to the fragment's view lifecycle: timers, callbacks and the binding are released in
     * onDestroyView, so a late `getMapAsync` / `onMapLoaded` never touches a destroyed view. Calling attach again for
     * the same include reuses the existing host (no second `getMapAsync`, no duplicate timers).
     */
    fun attach(fragment: Fragment, b: ViewMapBinding, onReady: (GoogleMap) -> Unit): MapHost {
        (b.root.getTag(R.id.map_host_tag) as? MapHost)?.takeIf { !it.isDestroyed }?.let { it.whenReady(onReady); return it }
        val host = MapHost(fragment, b)
        b.root.setTag(R.id.map_host_tag, host)
        host.whenReady(onReady)
        host.start()
        return host
    }

    fun isNight(ctx: Context) =
        (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    fun fit(map: GoogleMap, points: List<LatLng>, paddingPx: Int) {
        if (points.isEmpty()) return
        if (points.size == 1) { map.animateCamera(CameraUpdateFactory.newLatLngZoom(points[0], 15f)); return }
        val bounds = LatLngBounds.builder().apply { points.forEach { include(it) } }.build()
        runCatching { map.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, paddingPx)) }
            .onFailure { map.moveCamera(CameraUpdateFactory.newLatLngZoom(points[0], 13f)) }
    }

    /**
     * Marker icons are cached per (kind, theme, density): live screens update markers every few seconds and used to
     * allocate a new bitmap + descriptor on every update.
     */
    private val iconCache = HashMap<String, BitmapDescriptor>()

    private fun cacheKey(ctx: Context, kind: String) = "$kind:${isNight(ctx)}:${ctx.resources.displayMetrics.density}"

    /** Circular bus marker: primary token background with the bus glyph in on-primary. */
    fun busIcon(ctx: Context, stale: Boolean = false): BitmapDescriptor = iconCache.getOrPut(cacheKey(ctx, "bus:$stale")) {
        val size = (40 * ctx.resources.displayMetrics.density).toInt()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = ContextCompat.getColor(ctx, if (stale) R.color.sbt_text_secondary else R.color.sbt_primary)
        c.drawCircle(size / 2f, size / 2f, size / 2f, p)
        p.color = ContextCompat.getColor(ctx, R.color.sbt_surface)
        p.style = Paint.Style.STROKE; p.strokeWidth = size * 0.06f
        c.drawCircle(size / 2f, size / 2f, size / 2f - p.strokeWidth, p)
        val d = ContextCompat.getDrawable(ctx, R.drawable.ic_bus)!!.mutate()
        d.setTint(ContextCompat.getColor(ctx, R.color.sbt_on_primary))
        val inset = (size * 0.24f).toInt()
        d.setBounds(inset, inset, size - inset, size - inset)
        d.draw(c)
        BitmapDescriptorFactory.fromBitmap(bmp)
    }

    fun stopIcon(ctx: Context, highlighted: Boolean): BitmapDescriptor = iconCache.getOrPut(cacheKey(ctx, "stop:$highlighted")) {
        val size = (if (highlighted) 22 else 16) * ctx.resources.displayMetrics.density
        val s = size.toInt()
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = ContextCompat.getColor(ctx, if (highlighted) R.color.sbt_info else R.color.sbt_primary)
        c.drawCircle(s / 2f, s / 2f, s / 2f, p)
        p.color = ContextCompat.getColor(ctx, R.color.sbt_surface)
        c.drawCircle(s / 2f, s / 2f, s / 4.5f, p)
        BitmapDescriptorFactory.fromBitmap(bmp)
    }

    /** "AIzaSy…Noy0" — enough to tell keys apart in a log without printing the key. */
    internal fun maskedKey(ctx: Context): String {
        val key = runCatching {
            @Suppress("DEPRECATION")
            ctx.packageManager.getApplicationInfo(ctx.packageName, PackageManager.GET_META_DATA).metaData?.getString("com.google.android.geo.API_KEY")
        }.getOrNull().orEmpty()
        return if (key.length < 12) "(none)" else key.take(6) + "…" + key.takeLast(4)
    }
}

/**
 * One map include's loading state machine (see [MapLoadPolicy] for the timings):
 * LOADING → (onMapReady) → waiting for tiles → (onMapLoaded) READY, or SLOW after 8 s and TILES_FAILED after 20 s.
 * `onMapLoaded` never fires when the Maps SDK can't authorise the key (API not enabled, billing off, package/SHA-1
 * restriction), so the timeout is the only signal; the overlay then explains that it's a key/API configuration
 * problem and offers Retry. Retry re-requests tiles on the existing map (markers stay valid) or, if the map never
 * initialised, re-creates the SupportMapFragment and calls getMapAsync again.
 */
class MapHost internal constructor(fragment: Fragment, binding: ViewMapBinding) : DefaultLifecycleObserver {
    private var fragment: Fragment? = fragment
    private var b: ViewMapBinding? = binding
    private val appContext = fragment.requireContext().applicationContext
    private val screen = fragment.javaClass.simpleName
    private val handler = Handler(Looper.getMainLooper())
    private val readyCallbacks = mutableListOf<(GoogleMap) -> Unit>()
    private var map: GoogleMap? = null
    private var startedAt = 0L
    private var attempt = 0
    private var asyncRequested = false
    private var lastFailureOffline = false
    /** Bumped when the SupportMapFragment is re-created, so a late callback from the old one is ignored. */
    private var generation = 0
    var phase: MapLoadPhase = MapLoadPhase.LOADING
        private set
    var isDestroyed = false
        private set

    private val slowRunnable = Runnable { onSlow() }
    private val timeoutRunnable = Runnable { onTimeout() }

    init {
        fragment.viewLifecycleOwner.lifecycle.addObserver(this)
        binding.mapRetry.setOnClickListener { retry() }
        // Back online while the overlay shows an error → try again by itself.
        val owner = fragment.viewLifecycleOwner
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                appContext.appContainer.connectivity.online.collect { online ->
                    if (online && (phase == MapLoadPhase.TILES_FAILED || phase == MapLoadPhase.INIT_FAILED) && lastFailureOffline) {
                        Log.i(MapSupport.TAG, "$screen: back online, retrying map load")
                        retry()
                    }
                }
            }
        }
    }

    fun whenReady(cb: (GoogleMap) -> Unit) {
        val m = map
        if (m != null) cb(m) else readyCallbacks += cb
    }

    internal fun start() {
        val ctx = fragment?.context ?: return
        val gms = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(ctx)
        Log.i(
            MapSupport.TAG,
            "$screen: attach key=${if (BuildConfig.HAS_MAPS_KEY) MapSupport.maskedKey(ctx) else "(missing)"} " +
                "gms=$gms gmsVersion=${runCatching { GoogleApiAvailability.GOOGLE_PLAY_SERVICES_VERSION_CODE }.getOrDefault(-1)} " +
                "online=${appContext.appContainer.connectivity.isOnline} night=${MapSupport.isNight(ctx)}",
        )
        if (!BuildConfig.HAS_MAPS_KEY) { fatal(ctx.getString(R.string.map_no_key), null, retryable = false); return }
        if (gms != ConnectionResult.SUCCESS) {
            fatal(ctx.getString(R.string.map_no_play_services), GoogleApiAvailability.getInstance().getErrorString(gms), retryable = true)
            return
        }
        load()
    }

    /** Public so screens can offer their own retry; safe to call any time while the view exists. */
    fun retry() {
        if (isDestroyed) return
        attempt++
        Log.i(MapSupport.TAG, "$screen: retry #$attempt (mapReady=${map != null}, phase=$phase)")
        val m = map
        if (m == null) {
            // The map never initialised: replace the SupportMapFragment and ask again.
            val f = fragment ?: return
            if (f.childFragmentManager.isStateSaved) return
            runCatching {
                f.childFragmentManager.beginTransaction().replace(R.id.map_fragment, SupportMapFragment.newInstance()).commitNow()
            }.onFailure { Log.w(MapSupport.TAG, "$screen: could not re-create map fragment", it) }
            asyncRequested = false
            generation++
            start()
        } else {
            // Same GoogleMap (callers' markers stay valid): force a fresh tile request and wait for it again.
            showLoading()
            armTimers()
            m.mapType = GoogleMap.MAP_TYPE_NONE
            m.mapType = GoogleMap.MAP_TYPE_NORMAL
            m.setOnMapLoadedCallback { onLoaded() }
        }
    }

    private fun load() {
        val f = fragment ?: return
        val mapFragment = f.childFragmentManager.findFragmentById(R.id.map_fragment) as? SupportMapFragment
        if (mapFragment == null) { fatal(f.getString(R.string.map_error), null, retryable = true); return }
        showLoading()
        armTimers()
        if (asyncRequested) return
        asyncRequested = true
        val gen = generation
        mapFragment.getMapAsync { m -> if (gen == generation) onMapReady(m) else Log.w(MapSupport.TAG, "$screen: ignoring map from a replaced fragment") }
    }

    private fun onMapReady(m: GoogleMap) {
        if (isDestroyed) return
        val ctx = fragment?.context ?: return
        Log.i(MapSupport.TAG, "$screen: onMapReady after ${SystemClock.elapsedRealtime() - startedAt} ms")
        if (MapSupport.isNight(ctx)) {
            runCatching { m.setMapStyle(MapStyleOptions.loadRawResourceStyle(ctx, R.raw.map_style_dark)) }
                .onFailure { Log.w(MapSupport.TAG, "$screen: dark style failed", it) }
        }
        m.uiSettings.isMapToolbarEnabled = false
        m.uiSettings.isZoomControlsEnabled = false
        m.uiSettings.isCompassEnabled = true
        m.uiSettings.isRotateGesturesEnabled = true
        m.setOnMapLoadedCallback { onLoaded() }
        map = m
        if (phase == MapLoadPhase.INIT_FAILED) { showLoading(); armTimers() } // late init after the timeout
        val pending = readyCallbacks.toList()
        readyCallbacks.clear()
        pending.forEach { it(m) }
    }

    private fun onLoaded() {
        if (isDestroyed) return
        Log.i(MapSupport.TAG, "$screen: tiles loaded (onMapLoaded) after ${SystemClock.elapsedRealtime() - startedAt} ms, attempt $attempt")
        cancelTimers()
        phase = MapLoadPhase.READY
        b?.mapOverlay?.isVisible = false
    }

    private fun onSlow() {
        if (isDestroyed || phase == MapLoadPhase.READY) return
        phase = MapLoadPhase.SLOW
        Log.w(MapSupport.TAG, "$screen: map still loading after ${MapLoadPolicy.SLOW_AFTER_MS} ms (mapReady=${map != null})")
        b?.mapMessage?.setText(R.string.map_slow)
    }

    private fun onTimeout() {
        if (isDestroyed || phase == MapLoadPhase.READY) return
        val ctx = fragment?.context ?: return
        val online = appContext.appContainer.connectivity.isOnline
        lastFailureOffline = !online
        val reason = MapLoadPolicy.failureReason(mapReady = map != null, online = online)
        phase = if (map != null) MapLoadPhase.TILES_FAILED else MapLoadPhase.INIT_FAILED
        Log.e(
            MapSupport.TAG,
            "$screen: map load timed out after ${MapLoadPolicy.TIMEOUT_MS} ms reason=$reason mapReady=${map != null} " +
                "online=$online key=${MapSupport.maskedKey(ctx)} package=${ctx.packageName}. If online, the Maps SDK could not " +
                "authorise this key: enable 'Maps SDK for Android' + billing in Google Cloud and allow this package + signing SHA-1.",
        )
        val (title, detail) = when (reason) {
            MapLoadPolicy.Reason.OFFLINE -> ctx.getString(R.string.map_offline) to ctx.getString(R.string.map_offline_detail)
            MapLoadPolicy.Reason.TILES_NOT_AUTHORISED -> ctx.getString(R.string.map_tiles_failed) to ctx.getString(R.string.map_tiles_failed_detail)
            MapLoadPolicy.Reason.INIT_FAILED -> ctx.getString(R.string.map_error) to ctx.getString(R.string.map_init_failed_detail)
        }
        showError(title, detail, retryable = true)
    }

    private fun armTimers() {
        cancelTimers()
        startedAt = SystemClock.elapsedRealtime()
        handler.postDelayed(slowRunnable, MapLoadPolicy.SLOW_AFTER_MS)
        handler.postDelayed(timeoutRunnable, MapLoadPolicy.TIMEOUT_MS)
    }

    private fun cancelTimers() {
        handler.removeCallbacks(slowRunnable)
        handler.removeCallbacks(timeoutRunnable)
    }

    private fun showLoading() {
        phase = MapLoadPhase.LOADING
        val v = b ?: return
        v.mapOverlay.isVisible = true
        v.mapProgress.isVisible = true
        v.mapMessage.setText(R.string.map_loading)
        v.mapDetail.isVisible = false
        v.mapRetry.isVisible = false
    }

    private fun fatal(message: String, detail: String?, retryable: Boolean) {
        Log.e(MapSupport.TAG, "$screen: map unavailable: $message ${detail.orEmpty()}")
        phase = MapLoadPhase.INIT_FAILED
        showError(message, detail, retryable)
    }

    private fun showError(message: String, detail: String?, retryable: Boolean) {
        cancelTimers()
        val v = b ?: return
        v.mapOverlay.isVisible = true
        v.mapProgress.isVisible = false
        v.mapMessage.text = message
        v.mapDetail.text = detail
        v.mapDetail.isVisible = !detail.isNullOrBlank()
        v.mapRetry.isVisible = retryable
    }

    override fun onDestroy(owner: LifecycleOwner) {
        isDestroyed = true
        cancelTimers()
        handler.removeCallbacksAndMessages(null)
        runCatching { map?.setOnMapLoadedCallback(null) }
        readyCallbacks.clear()
        b?.let { it.mapRetry.setOnClickListener(null); it.root.setTag(R.id.map_host_tag, null) }
        owner.lifecycle.removeObserver(this)
        map = null
        b = null
        fragment = null
    }
}

/** Smoothly moves an existing marker between valid updates instead of re-creating it. */
class MarkerAnimator {
    private val animators = HashMap<Marker, ValueAnimator>()

    fun animateTo(marker: Marker, target: LatLng, durationMs: Long = 1_200L) {
        animators.remove(marker)?.cancel()
        val start = marker.position
        if (start == target) return
        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = LinearInterpolator()
            addUpdateListener {
                val t = it.animatedFraction.toDouble()
                marker.position = LatLng(start.latitude + (target.latitude - start.latitude) * t, start.longitude + (target.longitude - start.longitude) * t)
            }
        }
        animators[marker] = anim
        anim.start()
    }

    /** Called from onDestroyView: stops every running animation and drops the marker references. */
    fun cancelAll() { animators.values.forEach { it.removeAllUpdateListeners(); it.cancel() }; animators.clear() }
}
