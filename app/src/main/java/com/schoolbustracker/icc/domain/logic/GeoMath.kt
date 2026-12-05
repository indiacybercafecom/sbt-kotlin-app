package com.schoolbustracker.icc.domain.logic

import com.schoolbustracker.icc.domain.models.LatLngPoint
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

object GeoMath {
    private const val EARTH_RADIUS_M = 6_371_000.0

    fun isValid(lat: Double?, lng: Double?): Boolean =
        lat != null && lng != null && !lat.isNaN() && !lng.isNaN() &&
            lat in -90.0..90.0 && lng in -180.0..180.0 && !(lat == 0.0 && lng == 0.0)

    /** Great-circle distance in metres. */
    fun distanceMeters(a: LatLngPoint, b: LatLngPoint): Double {
        val dLat = Math.toRadians(b.latitude - a.latitude)
        val dLng = Math.toRadians(b.longitude - a.longitude)
        val h = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(a.latitude)) * cos(Math.toRadians(b.latitude)) * sin(dLng / 2) * sin(dLng / 2)
        return 2 * EARTH_RADIUS_M * atan2(sqrt(h), sqrt(1 - h))
    }

    fun pathLengthMeters(points: List<LatLngPoint>): Double =
        points.zipWithNext().sumOf { (a, b) -> distanceMeters(a, b) }

    /**
     * Projects [p] onto segment a→b using a local equirectangular approximation (fine for bus-stop spacing).
     * Returns the fraction t in [0,1] along the segment and the distance from p to the projection in metres.
     */
    fun projectOnSegment(p: LatLngPoint, a: LatLngPoint, b: LatLngPoint): Pair<Double, Double> {
        val lat0 = Math.toRadians(a.latitude)
        fun x(q: LatLngPoint) = Math.toRadians(q.longitude) * cos(lat0) * EARTH_RADIUS_M
        fun y(q: LatLngPoint) = Math.toRadians(q.latitude) * EARTH_RADIUS_M
        val ax = x(a); val ay = y(a); val bx = x(b); val by = y(b); val px = x(p); val py = y(p)
        val dx = bx - ax; val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0.0) 0.0 else max(0.0, min(1.0, ((px - ax) * dx + (py - ay) * dy) / len2))
        val cx = ax + t * dx; val cy = ay + t * dy
        val d = sqrt((px - cx) * (px - cx) + (py - cy) * (py - cy))
        return t to d
    }
}
