package com.schoolbustracker.icc.domain.logic

import com.schoolbustracker.icc.domain.models.LatLngPoint
import com.schoolbustracker.icc.domain.models.Stop

sealed interface Estimate {
    data class Available(val remainingMeters: Double, val etaMinutes: Int?) : Estimate
    data class Unavailable(val reason: String) : Estimate
}

/**
 * Remaining distance along the route polyline from the bus to the target stop, and an ETA only when a
 * valid recent speed exists. Returns [Estimate.Unavailable] instead of guessing (PRD §8.3).
 */
object EtaCalculator {
    const val MAX_OFF_ROUTE_M = 500.0
    const val MIN_SPEED_KMH = 5.0
    const val STALE_AFTER_MS = 2 * 60_000L

    fun estimate(
        bus: LatLngPoint?,
        lastUpdateMs: Long?,
        speedKmh: Double?,
        stops: List<Stop>,
        targetStopName: String?,
        nowMs: Long,
    ): Estimate {
        if (bus == null || !GeoMath.isValid(bus.latitude, bus.longitude)) return Estimate.Unavailable("No live location")
        if (lastUpdateMs == null || nowMs - lastUpdateMs > STALE_AFTER_MS) return Estimate.Unavailable("Location is not current")
        val ordered = stops.sortedBy { it.order }.filter { GeoMath.isValid(it.latitude, it.longitude) }
        if (ordered.size < 2) return Estimate.Unavailable("Route has no stops")
        val targetIdx = ordered.indexOfFirst { it.name.equals(targetStopName?.trim(), ignoreCase = true) }
        if (targetIdx < 0) return Estimate.Unavailable("Pickup stop not set")

        // Nearest route segment to the bus.
        var bestSeg = -1; var bestT = 0.0; var bestD = Double.MAX_VALUE
        for (i in 0 until ordered.size - 1) {
            val (t, d) = GeoMath.projectOnSegment(bus, ordered[i].point, ordered[i + 1].point)
            if (d < bestD) { bestD = d; bestSeg = i; bestT = t }
        }
        if (bestSeg < 0 || bestD > MAX_OFF_ROUTE_M) return Estimate.Unavailable("Bus is off the planned route")
        // Bus already past the target stop.
        if (bestSeg >= targetIdx) {
            return if (bestSeg == targetIdx && bestT == 0.0) Estimate.Available(bestD, etaMinutes(bestD, speedKmh))
            else Estimate.Unavailable("Bus has passed this stop")
        }
        val segLen = GeoMath.distanceMeters(ordered[bestSeg].point, ordered[bestSeg + 1].point)
        var remaining = segLen * (1 - bestT) + bestD
        for (i in bestSeg + 1 until targetIdx) remaining += GeoMath.distanceMeters(ordered[i].point, ordered[i + 1].point)
        return Estimate.Available(remaining, etaMinutes(remaining, speedKmh))
    }

    /** ETA in minutes only with a real, meaningful speed; null otherwise (distance is still shown). */
    fun etaMinutes(remainingMeters: Double, speedKmh: Double?): Int? =
        speedKmh?.takeIf { it >= MIN_SPEED_KMH && !it.isNaN() }
            ?.let { Math.round((remainingMeters / 1000.0) / it * 60.0).toInt().coerceAtLeast(1) }
}
