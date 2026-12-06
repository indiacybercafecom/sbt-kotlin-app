package com.schoolbustracker.icc.perf

import com.schoolbustracker.icc.domain.logic.FreshnessPolicy
import com.schoolbustracker.icc.utils.RenderMemo
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/**
 * Bus detail screen during a live trip: every bus_locations write (every 5 s) re-rendered the whole screen, and
 * 1.0.0's DetailScreen removed and re-inflated all 9 field rows and 8 action buttons each time. 1.0.1 skips the
 * fields while their text is unchanged and keys the buttons on what they depend on (RenderMemo).
 */
class DetailRenderTest {
    @Test fun `bus detail re-inflations over 5 minutes of live updates`() {
        val fieldsMemo = RenderMemo(); val actionsMemo = RenderMemo()
        var beforeViews = 0; var afterViews = 0
        val start = 1_700_000_000_000L
        for (i in 0 until 60) {
            val now = start + i * 5_000L
            val speed = listOf(28, 30, 30, 31, 30, 29)[i % 6] // what the speed row shows, rounded to km/h
            val fields = listOf(
                "Registration" to "MH12AB1234", "Capacity" to "40", "Model" to "Tata", "Driver" to "R. Patil", "Phone" to "+91…",
                "Route" to "North", "Current trip" to "Active · 7:40", "Current location" to FreshnessPolicy.relative(now, now),
                "Speed" to String.format(Locale.US, "%d km/h", speed),
            )
            val actionsKey = listOf("bus-v1", "drivers-v1", "routes-v1", "trip-1", false)
            beforeViews += fields.size + 8
            if (fieldsMemo.changed(fields)) afterViews += fields.size
            if (actionsMemo.changed(actionsKey)) afterViews += 8
        }
        PerfStats.record("bus detail, 60 location ticks: views inflated before=$beforeViews after=$afterViews")
        assertEquals(60 * 17, beforeViews)
        assertEquals(true, afterViews < beforeViews / 2)
    }

    @Test fun `memo reports first value and changes only`() {
        val m = RenderMemo()
        assertEquals(true, m.changed(null))
        assertEquals(false, m.changed(null))
        assertEquals(true, m.changed(listOf(1)))
        assertEquals(false, m.changed(listOf(1)))
        m.reset()
        assertEquals(true, m.changed(listOf(1)))
    }
}
