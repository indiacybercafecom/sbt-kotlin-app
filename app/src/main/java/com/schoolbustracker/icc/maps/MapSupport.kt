package com.schoolbustracker.icc.maps

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.view.animation.LinearInterpolator
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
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
import com.schoolbustracker.icc.domain.models.LatLngPoint

fun LatLngPoint.toLatLng() = LatLng(latitude, longitude)

object MapSupport {
    private const val LOAD_TIMEOUT_MS = 20_000L

    /**
     * Attaches the map inside a `view_map` include with loading / error states and the dark style in
     * dark mode. [onReady] receives the map once; the caller then only moves markers (no redraws).
     */
    fun attach(fragment: Fragment, b: ViewMapBinding, onReady: (GoogleMap) -> Unit) {
        val ctx = fragment.requireContext()
        b.mapOverlay.isVisible = true
        b.mapProgress.isVisible = true
        b.mapMessage.setText(R.string.map_loading)
        if (!BuildConfig.HAS_MAPS_KEY) { error(b, ctx.getString(R.string.map_no_key)); return }
        val gms = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(ctx)
        if (gms != ConnectionResult.SUCCESS) { error(b, ctx.getString(R.string.map_no_play_services)); return }
        val mapFragment = fragment.childFragmentManager.findFragmentById(R.id.map_fragment) as? SupportMapFragment
            ?: run { error(b, ctx.getString(R.string.map_error)); return }
        var loaded = false
        val handler = Handler(Looper.getMainLooper())
        val timeout = Runnable {
            if (!loaded && fragment.view != null) {
                b.mapProgress.isVisible = false
                b.mapMessage.setText(R.string.map_slow)
            }
        }
        handler.postDelayed(timeout, LOAD_TIMEOUT_MS)
        mapFragment.getMapAsync { map ->
            if (fragment.view == null) return@getMapAsync
            if (isNight(ctx)) runCatching { map.setMapStyle(MapStyleOptions.loadRawResourceStyle(ctx, R.raw.map_style_dark)) }
            map.uiSettings.isMapToolbarEnabled = false
            map.uiSettings.isZoomControlsEnabled = false
            map.uiSettings.isCompassEnabled = true
            map.uiSettings.isRotateGesturesEnabled = true
            map.setOnMapLoadedCallback {
                loaded = true
                handler.removeCallbacks(timeout)
                if (fragment.view != null) b.mapOverlay.isVisible = false
            }
            onReady(map)
        }
    }

    private fun error(b: ViewMapBinding, message: String) {
        b.mapOverlay.isVisible = true
        b.mapProgress.isVisible = false
        b.mapMessage.text = message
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

    /** Circular bus marker: primary token background with the bus glyph in on-primary. */
    fun busIcon(ctx: Context, stale: Boolean = false): BitmapDescriptor {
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
        return BitmapDescriptorFactory.fromBitmap(bmp)
    }

    fun stopIcon(ctx: Context, highlighted: Boolean): BitmapDescriptor {
        val size = (if (highlighted) 22 else 16) * ctx.resources.displayMetrics.density
        val s = size.toInt()
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = ContextCompat.getColor(ctx, if (highlighted) R.color.sbt_info else R.color.sbt_primary)
        c.drawCircle(s / 2f, s / 2f, s / 2f, p)
        p.color = ContextCompat.getColor(ctx, R.color.sbt_surface)
        c.drawCircle(s / 2f, s / 2f, s / 4.5f, p)
        return BitmapDescriptorFactory.fromBitmap(bmp)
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

    fun cancelAll() { animators.values.forEach { it.cancel() }; animators.clear() }
}
