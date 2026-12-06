package com.schoolbustracker.icc.domain

import com.schoolbustracker.icc.domain.logic.MapLoadPolicy
import com.schoolbustracker.icc.maps.StopGeocoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapLoadPolicyTest {
    @Test fun `failure is classified from connectivity and map readiness`() {
        assertEquals(MapLoadPolicy.Reason.OFFLINE, MapLoadPolicy.failureReason(mapReady = true, online = false))
        assertEquals(MapLoadPolicy.Reason.OFFLINE, MapLoadPolicy.failureReason(mapReady = false, online = false))
        // Online, map initialised, but onMapLoaded never fired: tiles were not authorised for the key.
        assertEquals(MapLoadPolicy.Reason.TILES_NOT_AUTHORISED, MapLoadPolicy.failureReason(mapReady = true, online = true))
        assertEquals(MapLoadPolicy.Reason.INIT_FAILED, MapLoadPolicy.failureReason(mapReady = false, online = true))
    }

    @Test fun `slow message comes before the timeout`() {
        assertTrue(MapLoadPolicy.SLOW_AFTER_MS < MapLoadPolicy.TIMEOUT_MS)
        assertTrue(MapLoadPolicy.TIMEOUT_MS <= 30_000L)
    }

    @Test fun `stop title prefers a real place name over a house number`() {
        assertEquals("City Bus Stand", StopGeocoder.stopTitle("City Bus Stand", "MG Road", "Camp", "Pune", "City Bus Stand, MG Road, Pune"))
        assertEquals("MG Road", StopGeocoder.stopTitle("12", "MG Road", "Camp", "Pune", "12, MG Road, Pune"))
        assertEquals("Camp", StopGeocoder.stopTitle("12/4", null, "Camp", "Pune", "12/4, Camp, Pune"))
        assertEquals("Pune", StopGeocoder.stopTitle(null, " ", null, "Pune", "Pune, Maharashtra"))
        assertEquals("Unnamed Road", StopGeocoder.stopTitle(null, null, null, null, "Unnamed Road, India"))
    }
}
