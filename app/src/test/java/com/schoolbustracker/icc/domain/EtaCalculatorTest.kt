package com.schoolbustracker.icc.domain

import com.schoolbustracker.icc.domain.logic.Estimate
import com.schoolbustracker.icc.domain.logic.EtaCalculator
import com.schoolbustracker.icc.domain.models.LatLngPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaCalculatorTest {
    private val now = 1_000_000_000L
    private val stops = TestData.stops

    @Test fun `distance and eta along the route`() {
        val e = EtaCalculator.estimate(LatLngPoint(18.505, 73.850), now - 10_000, 30.0, stops, "D", now)
        assertTrue(e is Estimate.Available)
        e as Estimate.Available
        // From halfway A→B to D: 0.5 + 2 segments of ~1.112 km ≈ 2.78 km.
        assertEquals(2780.0, e.remainingMeters, 30.0)
        assertEquals(6, e.etaMinutes) // 2.78 km at 30 km/h ≈ 5.6 min
    }

    @Test fun `no eta without a reliable speed but distance remains`() {
        val e = EtaCalculator.estimate(LatLngPoint(18.505, 73.850), now - 10_000, null, stops, "D", now) as Estimate.Available
        assertNull(e.etaMinutes)
        val slow = EtaCalculator.estimate(LatLngPoint(18.505, 73.850), now - 10_000, 2.0, stops, "D", now) as Estimate.Available
        assertNull(slow.etaMinutes)
    }

    @Test fun `unavailable when stale, missing, off route, passed or unknown stop`() {
        assertTrue(EtaCalculator.estimate(null, now, 30.0, stops, "D", now) is Estimate.Unavailable)
        assertTrue(EtaCalculator.estimate(LatLngPoint(18.505, 73.85), now - 5 * 60_000, 30.0, stops, "D", now) is Estimate.Unavailable)
        assertTrue(EtaCalculator.estimate(LatLngPoint(18.505, 73.85), null, 30.0, stops, "D", now) is Estimate.Unavailable)
        assertTrue(EtaCalculator.estimate(LatLngPoint(18.505, 73.90), now, 30.0, stops, "D", now) is Estimate.Unavailable) // ~5 km off
        assertTrue(EtaCalculator.estimate(LatLngPoint(18.525, 73.85), now, 30.0, stops, "B", now) is Estimate.Unavailable)
        assertTrue(EtaCalculator.estimate(LatLngPoint(18.505, 73.85), now, 30.0, stops, "Z", now) is Estimate.Unavailable)
        assertTrue(EtaCalculator.estimate(LatLngPoint(18.505, 73.85), now, 30.0, stops.take(1), "A", now) is Estimate.Unavailable)
    }

    @Test fun `stop names match case-insensitively`() {
        assertTrue(EtaCalculator.estimate(LatLngPoint(18.505, 73.850), now, 30.0, stops, " c ", now) is Estimate.Available)
    }

    @Test fun `eta rounds up to at least one minute`() = assertEquals(1, EtaCalculator.etaMinutes(50.0, 40.0))
}
