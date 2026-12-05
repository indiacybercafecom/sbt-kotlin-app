package com.schoolbustracker.icc.domain

import com.schoolbustracker.icc.domain.logic.FixDecision
import com.schoolbustracker.icc.domain.logic.GpsFix
import com.schoolbustracker.icc.domain.logic.LocationFilter
import com.schoolbustracker.icc.domain.logic.PathSamplingPolicy
import com.schoolbustracker.icc.domain.logic.PathSimplifier
import com.schoolbustracker.icc.domain.models.LatLngPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationFilterTest {
    private val f = LocationFilter()
    private fun fix(lat: Double = 18.5, lng: Double = 73.85, acc: Float? = 8f, t: Long = 0L, speed: Float? = null) = GpsFix(lat, lng, acc, speed, null, t)

    @Test fun `first accurate fix is accepted`() = assertEquals(FixDecision.ACCEPT, f.evaluate(fix(), null))

    @Test fun `inaccurate or unknown accuracy is rejected`() {
        assertEquals(FixDecision.REJECT_INACCURATE, f.evaluate(fix(acc = 45f), null))
        assertEquals(FixDecision.REJECT_INACCURATE, f.evaluate(fix(acc = null), null))
        assertEquals(FixDecision.REJECT_INACCURATE, f.evaluate(fix(acc = 0f), null))
    }

    @Test fun `threshold is configurable`() = assertEquals(FixDecision.ACCEPT, LocationFilter(maxAccuracyM = 50f).evaluate(fix(acc = 45f), null))

    @Test fun `invalid coordinates are rejected`() {
        assertEquals(FixDecision.REJECT_INVALID, f.evaluate(fix(lat = 0.0, lng = 0.0), null))
        assertEquals(FixDecision.REJECT_INVALID, f.evaluate(fix(lat = 95.0), null))
        assertEquals(FixDecision.REJECT_INVALID, f.evaluate(fix(lat = Double.NaN), null))
    }

    @Test fun `insignificant movement is skipped until heartbeat`() {
        val last = fix(t = 0)
        assertEquals(FixDecision.SKIP_INSIGNIFICANT, f.evaluate(fix(lat = 18.50002, t = 5_000), last)) // ~2 m
        assertEquals(FixDecision.ACCEPT, f.evaluate(fix(lat = 18.50002, t = 31_000), last))
        assertEquals(FixDecision.ACCEPT, f.evaluate(fix(lat = 18.5002, t = 5_000), last)) // ~22 m
    }

    @Test fun `out of order fix is rejected`() = assertEquals(FixDecision.REJECT_STALE, f.evaluate(fix(lat = 18.51, t = 1_000), fix(t = 2_000)))

    @Test fun `speed only when reported`() {
        assertNull(f.speedKmh(fix(speed = null)))
        assertEquals(36.0, f.speedKmh(fix(speed = 10f))!!, 0.01)
    }

    @Test fun `path sampling every 30 s or 50 m`() {
        val p = PathSamplingPolicy()
        assertTrue(p.shouldAppend(fix(), null))
        assertFalse(p.shouldAppend(fix(lat = 18.5001, t = 10_000), fix(t = 0)))
        assertTrue(p.shouldAppend(fix(lat = 18.5001, t = 30_000), fix(t = 0)))
        assertTrue(p.shouldAppend(fix(lat = 18.501, t = 10_000), fix(t = 0)))
    }

    @Test fun `downsample keeps first and last`() {
        val pts = (0 until 1000).map { LatLngPoint(18.0 + it * 0.0001, 73.0) }
        val d = PathSimplifier.downsample(pts, 400)
        assertEquals(400, d.size)
        assertEquals(pts.first(), d.first())
        assertEquals(pts.last(), d.last())
        assertEquals(pts.take(10), PathSimplifier.downsample(pts.take(10), 400))
    }
}
