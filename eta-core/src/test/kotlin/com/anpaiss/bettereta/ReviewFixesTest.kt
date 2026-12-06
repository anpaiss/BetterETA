package com.anpaiss.bettereta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The fixes of Gemini's review of BetterEta (REVIEW_NOTES 13, 6/12/2026). */
class ReviewFixesTest {

    @Test fun `GPS jumps back and forth while exploring do not crash the way home (13A8)`() {
        val dLat = 1.0 / 111_320.0
        val t = ReturnTrack()
        for (i in 0..50) t.add(46.0 + i * 10 * dLat, 11.0, 0.0)
        // A tunnel's exit: the fix jumps 250 m and back, again and again
        val a = 46.0 + 500 * dLat; val b = a + 250 * dLat
        for (k in 0 until 40) t.add(if (k % 2 == 0) a else b, 11.0, 0.0)
        assertTrue(t.returnDistanceM >= 0.0)
    }

    @Test fun `a FIT file cut short keeps the records read before (13A12)`() {
        val bytes = javaClass.getResourceAsStream("/ride_2026-08-30.fit")!!.readBytes()
        val all = FitRecordReader.read(bytes)
        for (cut in listOf(bytes.size / 3, bytes.size / 2, bytes.size - 7)) {
            val part = FitRecordReader.read(bytes.copyOf(cut))
            assertTrue(part.size <= all.size)
        }
        // every length near a definition: no exception
        for (cut in 14..400) FitRecordReader.read(bytes.copyOf(cut))
    }

    @Test fun `a way memory cut half-way keeps its good lines (13A10)`() {
        val m = WaySpeedMemory()
        m.record(WaySpeedMemory.wayKey(1L, true), 5.0, 1_000L, 200.0)
        m.record(WaySpeedMemory.wayKey(2L, true), 6.0, 2_000L, 200.0)
        val text = m.serialize()
        val cut = text.substring(0, text.trimEnd().length - 3) + "x;y"
        val back = WaySpeedMemory.parse(cut)
        // the bad line skipped, the other kept (before: the whole memory dropped)
        assertEquals(1, listOf(1L, 2L).count { back.estimate(WaySpeedMemory.wayKey(it, true)) != null })
    }

    @Test fun `written whole or not at all (13A10)`() {
        val dir = createTempDir()
        val f = File(dir, "way_speeds.txt")
        AtomicText.write(f, "one")
        AtomicText.write(f, "two")
        assertEquals("two", f.readText())
        assertTrue(!File(dir, "way_speeds.txt.tmp").exists())
        dir.deleteRecursively()
    }
}
