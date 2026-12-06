package com.schoolbustracker.icc.domain.logic

import com.schoolbustracker.icc.domain.models.LatLngPoint

/** A GPS fix as received from the Fused Location Provider. */
data class GpsFix(
    val latitude: Double,
    val longitude: Double,
    val accuracyM: Float?,
    val speedMps: Float?,
    val bearingDeg: Float?,
    val timeMs: Long,
) {
    val point: LatLngPoint get() = LatLngPoint(latitude, longitude)
}

enum class FixDecision { ACCEPT, REJECT_INACCURATE, REJECT_INVALID, SKIP_INSIGNIFICANT, REJECT_STALE }

/**
 * Location quality policy (PRD §7.3). Thresholds are constructor parameters so they stay configurable.
 */
class LocationFilter(
    val maxAccuracyM: Float = MAX_ACCURACY_M,
    val minDistanceM: Double = MIN_DISTANCE_M,
    val heartbeatMs: Long = HEARTBEAT_MS,
) {
    fun evaluate(fix: GpsFix, lastSent: GpsFix?): FixDecision {
        if (!GeoMath.isValid(fix.latitude, fix.longitude)) return FixDecision.REJECT_INVALID
        val acc = fix.accuracyM
        if (acc == null || acc <= 0f || acc > maxAccuracyM) return FixDecision.REJECT_INACCURATE
        if (lastSent == null) return FixDecision.ACCEPT
        if (fix.timeMs < lastSent.timeMs) return FixDecision.REJECT_STALE
        val moved = GeoMath.distanceMeters(lastSent.point, fix.point)
        val elapsed = fix.timeMs - lastSent.timeMs
        return if (moved >= minDistanceM || elapsed >= heartbeatMs) FixDecision.ACCEPT else FixDecision.SKIP_INSIGNIFICANT
    }

    /** Speed in km/h only when the device reported it; never invented. */
    fun speedKmh(fix: GpsFix): Double? = fix.speedMps?.takeIf { it >= 0f && !it.isNaN() }?.let { it * 3.6 }

    companion object {
        /** Fixes worse than this (metres) are ignored. */
        const val MAX_ACCURACY_M = 30f
        const val MIN_DISTANCE_M = 10.0
        /** Re-send an unchanged position at most this often so viewers know the bus is still live. */
        const val HEARTBEAT_MS = 30_000L
        const val UPDATE_INTERVAL_MS = 5_000L
        /**
         * Distance gate handed to the Fused Location Provider. 0 = deliver every 5 s fix; [LocationFilter] then
         * drops < [MIN_DISTANCE_M] moves itself. (1.0.0 used 10 m here, which made the provider withhold fixes while the
         * bus stood still, so the 30 s heartbeat never ran and a bus waiting > 2 min at a stop showed as stale.)
         * GPS priority and interval are unchanged (PRIORITY_HIGH_ACCURACY, 5 s).
         */
        const val MIN_UPDATE_DISTANCE_M = 0f
    }
}

/** Decides when to append a point to active_trips/{id}/path (contract: at most every ~30 s / 50 m). */
class PathSamplingPolicy(private val minIntervalMs: Long = 30_000L, private val minDistanceM: Double = 50.0) {
    fun shouldAppend(fix: GpsFix, lastAppended: GpsFix?): Boolean {
        if (lastAppended == null) return true
        val elapsed = fix.timeMs - lastAppended.timeMs
        val moved = GeoMath.distanceMeters(lastAppended.point, fix.point)
        return elapsed >= minIntervalMs || moved >= minDistanceM
    }
}

object PathSimplifier {
    /** Evenly down-samples a path to at most [max] points, keeping first and last. */
    fun downsample(points: List<LatLngPoint>, max: Int): List<LatLngPoint> {
        if (points.size <= max || max < 2) return points
        val step = (points.size - 1).toDouble() / (max - 1)
        return (0 until max).map { points[Math.round(it * step).toInt().coerceIn(0, points.size - 1)] }
    }
}
