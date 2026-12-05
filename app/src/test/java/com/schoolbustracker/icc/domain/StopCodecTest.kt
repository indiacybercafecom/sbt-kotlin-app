package com.schoolbustracker.icc.domain

import com.schoolbustracker.icc.domain.logic.StopCodec
import com.schoolbustracker.icc.domain.models.Stop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StopCodecTest {
    @Test fun `round trip`() = assertEquals(TestData.stops, StopCodec.decode(StopCodec.encode(TestData.stops)))

    @Test fun `separators and backslashes in names survive`() {
        val stops = listOf(Stop("Gate | 2; East \\ side", 18.5, 73.8, 0), Stop("", -33.9, 151.2, 1))
        assertEquals(stops, StopCodec.decode(StopCodec.encode(stops)))
    }

    @Test fun `blank or corrupt input is safe`() {
        assertTrue(StopCodec.decode(null).isEmpty())
        assertTrue(StopCodec.decode("").isEmpty())
        assertEquals(1, StopCodec.decode("A|1.0|2.0|0;broken|x|y;B|z|2|1").size)
    }
}
