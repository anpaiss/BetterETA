package com.anpaiss.bettereta

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

class GoHomeLogTest {

    private val saved = Locale.getDefault()
    @Before fun us() = Locale.setDefault(Locale.US)
    @After fun back() = Locale.setDefault(saved)

    private fun log() = GoHomeLog(SimpleDateFormat("HH:mm", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") })

    // 13:03 UTC
    private val t0 = 13 * 3_600_000L + 3 * 60_000L

    @Test
    fun `the ride of 8 December, prediction and arrival`() {
        val g = log()
        g.start()
        assertTrue(g.active)
        assertEquals("start: 15.9 km left, predicted 71.0 min, arrival 14:14, day factor 0.64",
            g.predicted(t0, 71 * 60L, 15_900.0, 0.64))
        assertNull("only the first prediction", g.predicted(t0 + 60_000L, 70 * 60L, 15_000.0, 0.7))
        assertEquals("end (arrived) at 13:37: real 34.0 min, predicted 71.0 min, error +37.0 min (+109 %), 0.0 km left",
            g.end(t0 + 34 * 60_000L, 0.0, "arrived"))
        assertFalse(g.active)
        assertNull("once", g.end(t0 + 35 * 60_000L, 0.0, "ride ended"))
    }

    @Test
    fun `a second start while under way changes nothing`() {
        val g = log()
        g.start()
        g.predicted(t0, 30 * 60L, 8_000.0, 1.0)
        g.start()   // the Karoo recalculating the way home
        assertNull(g.predicted(t0 + 60_000L, 20 * 60L, 6_000.0, 1.0))
        assertEquals("end (ride ended) at 13:43: real 40.0 min, predicted 30.0 min, error -10.0 min (-25 %), 1.2 km left",
            g.end(t0 + 40 * 60_000L, 1_200.0, "ride ended"))
    }

    @Test
    fun `nothing is logged without a start or before a prediction`() {
        val g = log()
        assertNull(g.predicted(t0, 600L, 5_000.0, 1.0))
        assertNull(g.end(t0, 0.0, "arrived"))
        g.start()
        assertNull(g.end(t0, 3_000.0, "navigation closed"))
        assertFalse(g.active)
    }
}
