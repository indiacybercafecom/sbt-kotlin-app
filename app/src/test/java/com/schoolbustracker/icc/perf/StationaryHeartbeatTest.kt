package com.schoolbustracker.icc.perf

import com.schoolbustracker.icc.domain.logic.FixDecision
import com.schoolbustracker.icc.domain.logic.FreshnessPolicy
import com.schoolbustracker.icc.domain.logic.GeoMath
import com.schoolbustracker.icc.domain.logic.GpsFix
import com.schoolbustracker.icc.domain.logic.LocationFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Driver tracking, stationary bus. Model: the Fused Location Provider produces a fix every 5 s
 * (PRIORITY_HIGH_ACCURACY, ±2 m jitter, 8 m accuracy) and, per LocationRequest.setMinUpdateDistanceMeters, withholds
 * fixes closer than the distance gate to the last *delivered* fix. Delivered fixes go through the real
 * [LocationFilter] exactly as LocationTrackingService.handle() does. 12-minute trip: 3 min driving (~30 km/h),
 * 5 min waiting at a stop, 4 min driving.
 */
class StationaryHeartbeatTest {
    private data class Result(val delivered: Int, val uploads: Int, val maxGapS: Long, val staleSeconds: Int)

    private fun simulate(gateM: Float): Result {
        val filter = LocationFilter()
        var lat = 18.5200; val lng = 73.8560
        var lastDelivered: GpsFix? = null
        var lastSent: GpsFix? = null
        val uploadTimes = mutableListOf<Long>()
        var delivered = 0
        for (i in 0..(12 * 60 / 5)) {
            val t = i * 5_000L
            val moving = t < 3 * 60_000L || t >= 8 * 60_000L
            if (moving) lat += 0.000375 // ≈ 41.7 m per 5 s ≈ 30 km/h
            val jitter = ((i * 7919) % 5 - 2) * 0.000009 // deterministic ±2 m
            val fix = GpsFix(lat + jitter, lng, 8f, if (moving) 8.3f else 0f, null, t)
            val gateOk = lastDelivered == null || GeoMath.distanceMeters(lastDelivered.point, fix.point) >= gateM
            if (!gateOk) continue
            lastDelivered = fix; delivered++
            if (filter.evaluate(fix, lastSent) == FixDecision.ACCEPT) { lastSent = fix; uploadTimes += t }
        }
        val gaps = uploadTimes.zipWithNext { a, b -> (b - a) / 1000 }
        // Seconds during which a viewer would see the bus as stale (FreshnessPolicy, 2 min).
        var stale = 0
        for (s in 0..(12 * 60)) {
            val now = s * 1000L
            val last = uploadTimes.lastOrNull { it <= now } ?: continue
            if (now - last > FreshnessPolicy.STALE_AFTER_MS) stale++
        }
        return Result(delivered, uploadTimes.size, gaps.maxOrNull() ?: 0, stale)
    }

    @Test fun `stationary bus keeps its 30 s heartbeat and never goes stale`() {
        val before = simulate(10f)                                    // 1.0.0: setMinUpdateDistanceMeters(10f)
        val after = simulate(LocationFilter.MIN_UPDATE_DISTANCE_M)    // 1.0.1: 0 m gate, filter does the thinning
        PerfStats.record("stationary-stop simulation (12 min, 5 min stop): before gate=10m delivered=${before.delivered} uploads=${before.uploads} maxGap=${before.maxGapS}s staleFor=${before.staleSeconds}s | after gate=0m delivered=${after.delivered} uploads=${after.uploads} maxGap=${after.maxGapS}s staleFor=${after.staleSeconds}s")
        assertTrue(before.maxGapS >= 300)
        assertTrue(before.staleSeconds > 0)
        assertTrue(after.maxGapS <= 30)
        assertEquals(0, after.staleSeconds)
    }

    @Test fun `gps accuracy and interval are unchanged`() {
        assertEquals(5_000L, LocationFilter.UPDATE_INTERVAL_MS)
        assertEquals(30f, LocationFilter.MAX_ACCURACY_M)
        assertEquals(10.0, LocationFilter.MIN_DISTANCE_M, 0.0)
        assertEquals(30_000L, LocationFilter.HEARTBEAT_MS)
    }
}
