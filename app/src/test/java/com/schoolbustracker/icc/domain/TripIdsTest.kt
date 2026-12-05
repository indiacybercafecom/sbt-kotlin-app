package com.schoolbustracker.icc.domain

import com.schoolbustracker.icc.domain.logic.TripIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class TripIdsTest {
    private val utc = TimeZone.getTimeZone("UTC")

    @Test fun `format is busId_yyyyMMddHHmm`() {
        // 2026-12-05T12:34:56Z
        assertEquals("bus1_202612051234", TripIds.create("bus1", 1796474096000L, utc))
    }

    @Test fun `same minute gives the same id (idempotent retry)`() {
        assertEquals(TripIds.create("b", 1796474041000L, utc), TripIds.create("b", 1796474099000L, utc)) // 12:34:01 vs 12:34:59
        assertNotEquals(TripIds.create("b", 1796474096000L, utc), TripIds.create("b", 1796474100000L, utc)) // 12:34:56 vs 12:35:00
    }

    @Test fun `path-unsafe characters are replaced`() {
        val id = TripIds.create("a/b.c#d", 1796474096000L, utc)
        assertTrue(id.startsWith("a-b-c-d_"))
    }

    @Test fun `suffix variant differs from base`() {
        val base = TripIds.create("bus1", 1796474096000L, utc)
        assertTrue(TripIds.withSuffix(base, 1796474096000L).startsWith(base + "_"))
    }
}
