package com.schoolbustracker.icc.maps

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.resume

/**
 * On-device geocoding for the stop picker via [android.location.Geocoder] (no Geocoding / Places web API: those are
 * not enabled for the project's key). API 33+ uses the async listener form; older versions run the blocking call on
 * Dispatchers.IO. Never runs on the main thread, never throws: "no geocoder", "no results" and backend errors come
 * back as [GeoResult] values the UI can show.
 */
class StopGeocoder(context: Context) {
    private val appContext = context.applicationContext
    private val geocoder by lazy { Geocoder(appContext, Locale.getDefault()) }

    /** False on devices without a geocoding backend (some AOSP builds / emulators without Play services). */
    val isAvailable: Boolean get() = Geocoder.isPresent()

    sealed interface GeoResult {
        data class Found(val places: List<Place>) : GeoResult
        data object NoResults : GeoResult
        data object Unavailable : GeoResult
        data class Failed(val message: String?) : GeoResult
    }

    data class Place(val title: String, val address: String, val latitude: Double, val longitude: Double)

    /** Forward search, biased to a ~±0.5° box around [near] first, then unbounded. */
    suspend fun search(query: String, near: Pair<Double, Double>?, max: Int = 6): GeoResult {
        val q = query.trim()
        if (q.length < 2) return GeoResult.NoResults
        if (!isAvailable) return GeoResult.Unavailable
        return try {
            var list = if (near != null) byName(q, max, near) else emptyList()
            if (list.isEmpty()) list = byName(q, max, null)
            val places = list.filter { it.hasLatitude() && it.hasLongitude() }.map { it.toPlace() }
                .distinctBy { "%.5f,%.5f".format(Locale.US, it.latitude, it.longitude) }
            if (places.isEmpty()) GeoResult.NoResults else GeoResult.Found(places)
        } catch (e: IOException) {
            Log.w(TAG, "search failed: ${e.message}")
            GeoResult.Failed(e.message)
        } catch (e: IllegalArgumentException) {
            GeoResult.NoResults
        }
    }

    /** Reverse geocode; null when no backend / no result / error (the UI then shows coordinates only). */
    suspend fun reverse(latitude: Double, longitude: Double): Place? {
        if (!isAvailable) return null
        return try {
            fromLocation(latitude, longitude).firstOrNull()?.toPlace()?.copy(latitude = latitude, longitude = longitude)
        } catch (e: IOException) {
            Log.w(TAG, "reverse failed: ${e.message}"); null
        } catch (e: IllegalArgumentException) { null }
    }

    private suspend fun byName(q: String, max: Int, near: Pair<Double, Double>?): List<Address> {
        val box = near?.let { (lat, lng) ->
            doubleArrayOf((lat - BOX).coerceAtLeast(-90.0), (lng - BOX).coerceAtLeast(-180.0), (lat + BOX).coerceAtMost(90.0), (lng + BOX).coerceAtMost(180.0))
        }
        return if (Build.VERSION.SDK_INT >= 33) byNameAsync(q, max, box)
        else withContext(Dispatchers.IO) {
            @Suppress("DEPRECATION")
            (if (box == null) geocoder.getFromLocationName(q, max) else geocoder.getFromLocationName(q, max, box[0], box[1], box[2], box[3])).orEmpty()
        }
    }

    @RequiresApi(33)
    private suspend fun byNameAsync(q: String, max: Int, box: DoubleArray?): List<Address> = awaitListener { l ->
        if (box == null) geocoder.getFromLocationName(q, max, l) else geocoder.getFromLocationName(q, max, box[0], box[1], box[2], box[3], l)
    }

    private suspend fun fromLocation(lat: Double, lng: Double): List<Address> =
        if (Build.VERSION.SDK_INT >= 33) awaitListener { l -> geocoder.getFromLocation(lat, lng, 1, l) }
        else withContext(Dispatchers.IO) {
            @Suppress("DEPRECATION")
            geocoder.getFromLocation(lat, lng, 1).orEmpty()
        }

    /** The listener form has no cancellation; a timeout keeps a dead backend from hanging the UI. */
    @RequiresApi(33)
    private suspend fun awaitListener(call: (Geocoder.GeocodeListener) -> Unit): List<Address> =
        withTimeoutOrNull(TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                val listener = object : Geocoder.GeocodeListener {
                    override fun onGeocode(addresses: MutableList<Address>) { if (cont.isActive) cont.resume(addresses.toList()) }
                    override fun onError(errorMessage: String?) { if (cont.isActive) cont.resume(emptyList()); Log.w(TAG, "geocoder error: $errorMessage") }
                }
                try { call(listener) } catch (e: Exception) { if (cont.isActive) cont.resume(emptyList()); Log.w(TAG, "geocoder threw", e) }
            }
        } ?: throw IOException("Geocoder timed out")

    private fun Address.toPlace(): Place {
        val lines = (0..maxAddressLineIndex).mapNotNull { getAddressLine(it) }.filter { it.isNotBlank() }
        val full = lines.joinToString(", ").ifBlank {
            listOfNotNull(featureName, thoroughfare, subLocality, locality, adminArea, postalCode).distinct().joinToString(", ")
        }
        return Place(stopTitle(featureName, thoroughfare, subLocality, locality, full), full, latitude, longitude)
    }

    companion object {
        private const val TAG = "SBT-Geocoder"
        private const val BOX = 0.5
        private const val TIMEOUT_MS = 10_000L

        /**
         * A short, human stop name from an address: the place/feature name unless it's only a house number, then the
         * street, then the neighbourhood / city, then the first part of the full address.
         */
        fun stopTitle(feature: String?, street: String?, subLocality: String?, locality: String?, full: String): String {
            val f = feature?.trim().orEmpty()
            val usableFeature = f.isNotEmpty() && !f.all { it.isDigit() || it == '-' || it == '/' || it == ' ' } && f.length <= 60
            return when {
                usableFeature -> f
                !street.isNullOrBlank() -> street.trim()
                !subLocality.isNullOrBlank() -> subLocality.trim()
                !locality.isNullOrBlank() -> locality.trim()
                else -> full.substringBefore(',').trim()
            }
        }
    }
}
