package com.anpaiss.bettereta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Two time scales: a long base per bucket plus a day factor learned during
 * the ride. The factor is what lets ten slow minutes of climbing lower the
 * flat and the descent still ahead, and what dies with the ride so the next
 * one starts from the base again.
 */
class DayFactorTest {

    private fun trained(): AdaptiveSpeedModel = AdaptiveSpeedModel().apply {
        restore(AdaptiveSpeedModel.Snapshot(
            overallEma = 7.63, overallSamples = 67661,
            bucketEmas   = listOf(7.7, 6.5, 6.0, 3.8, 3.4, 3.0),
            bucketCounts = listOf(15785, 9000, 9994, 8499, 16288, 8095),
        ))
    }

    /** The factor ignores the first kilometre (town, queues): ride it at the base speed, which teaches nothing. */
    private fun AdaptiveSpeedModel.pastWarmUp(flatMs: Double) = repeat((1000 / flatMs).toInt() + 2) { update(flatMs, 0.0) }

    @Test
    fun `a fresh ride predicts the base`() {
        val m = trained()
        assertEquals(1.0, m.currentDayFactor, 1e-9)
        assertEquals(6.0, m.predictSpeed(0.0), 1e-9)
        assertEquals(3.4, m.predictSpeed(8.0), 1e-9)
    }

    @Test
    fun `slow climbing lowers the prediction for flat gradients not yet ridden, not for descents`() {
        val m = trained().apply { pastWarmUp(6.0) }
        repeat(600) { m.update(3.4 * 0.6, 8.0) }       // ten minutes at 60% of the base on the steep bucket
        // Global prior 400 (17/09, was 120): (400 + 600 × 0.6) / 1000 = 0.76 — it used to reach 0.67
        assertTrue("factor ${m.currentDayFactor}", m.currentDayFactor in 0.7..0.85)
        val flat = m.predictSpeed(0.0)
        assertTrue("flat $flat should be scaled by the global factor", flat < 6.0 * 0.85 && flat > 6.0 * 0.6)
        // 08/12: on a descent gravity rides, not the legs that were slow on the climb
        assertEquals(7.7, m.predictSpeed(-10.0), 1e-9)
    }

    @Test
    fun `a day factor of 0_64 learned on climbs leaves a known descent at its remembered speed`() {
        // 08/12: 0.64 from a slow snowy climb, then Go Home, 16 km mostly downhill on ways ridden before
        val m = trainedBySurface().apply { pastWarmUp(4.9) }
        repeat(2400) { m.update(3.6 * 0.5, 8.0, Surface.PAVED) }
        val f = m.dayFactorForSurface(Surface.PAVED)
        assertTrue("climb factor $f", f in 0.6..0.7)
        // The remembered speed of a descending way is rescaled by 1, not by the climb's factor
        assertEquals(1.0, m.wayFactorFor(-8.0, Surface.PAVED), 1e-9)
        assertEquals(1.0, m.wayFactorFor(-8.0), 1e-9)
        assertEquals(9.2, m.predictSpeed(-8.0, Surface.PAVED), 1e-9)
        // Climbs and flats keep the factor of the day, both for the buckets and for the way memory
        assertEquals(f, m.wayFactorFor(8.0, Surface.PAVED), 1e-9)
        assertEquals(f, m.wayFactorFor(-3.0, Surface.PAVED), 1e-9)
        assertTrue(m.predictSpeed(0.0, Surface.PAVED) < 6.3 * 0.7)
        assertTrue(m.predictSpeed(8.0, Surface.PAVED) < 3.6 * 0.6)
    }

    @Test
    fun `the descent learns its own factor within minutes`() {
        val fast = trainedBySurface().apply { pastWarmUp(4.9) }
        repeat(2400) { fast.update(3.6 * 0.5, 8.0, Surface.PAVED) }
        repeat(300) { fast.update(9.2 * 1.2, -8.0, Surface.PAVED) }   // five minutes at 1.2× the base
        assertTrue("way ${fast.wayFactorFor(-8.0, Surface.PAVED)}", fast.wayFactorFor(-8.0, Surface.PAVED) > 1.08)
        assertTrue("bucket ${fast.predictSpeed(-8.0, Surface.PAVED)}", fast.predictSpeed(-8.0, Surface.PAVED) > 9.2 * 1.08)

        // An icy descent really is slow: it says so itself
        val icy = trainedBySurface().apply { pastWarmUp(4.9) }
        repeat(600) { icy.update(9.2 * 0.6, -8.0, Surface.PAVED) }
        assertTrue("way ${icy.wayFactorFor(-8.0, Surface.PAVED)}", icy.wayFactorFor(-8.0, Surface.PAVED) < 0.8)
        assertTrue("bucket ${icy.predictSpeed(-8.0, Surface.PAVED)}", icy.predictSpeed(-8.0, Surface.PAVED) < 9.2 * 0.8)
    }

    @Test
    fun `a fast day still speeds up the descent`() {
        val m = trainedBySurface().apply { pastWarmUp(4.9) }
        repeat(1200) { m.update(3.6 * 1.3, 8.0, Surface.PAVED) }
        val f = m.dayFactorForSurface(Surface.PAVED)
        assertTrue("factor $f", f > 1.1)
        assertEquals(f, m.wayFactorFor(-8.0, Surface.PAVED), 1e-9)
        assertEquals(9.2 * f, m.predictSpeed(-8.0, Surface.PAVED), 1e-9)
    }

    @Test
    fun `a bucket with its own samples uses its own factor over the global one`() {
        val m = trained().apply { pastWarmUp(6.0) }
        repeat(600) { m.update(3.4 * 0.6, 8.0) }       // climbing at 60%
        repeat(600) { m.update(7.7 * 1.0, -10.0) }     // descending at 100% of the base
        val descent = m.predictSpeed(-10.0)
        assertTrue("descent $descent should be near its base", descent > 7.7 * 0.9)
        val climb = m.predictSpeed(8.0)
        assertTrue("climb $climb should stay slow", climb < 3.4 * 0.7)
    }

    @Test
    fun `the base moves slowly while the factor moves fast`() {
        val m = trained()
        repeat(600) { m.update(3.0, 0.0) }             // ten minutes on the flat at half the base speed
        m.newRide()
        // Base after 600 samples over a 21600 window: nudged, not rewritten
        val base = m.predictSpeed(0.0)
        assertTrue("base $base", base > 5.6 && base < 6.0)
    }

    @Test
    fun `newRide resets the factor and keeps the base`() {
        val m = trained().apply { pastWarmUp(6.0) }
        repeat(600) { m.update(3.0, 0.0) }
        assertTrue(m.currentDayFactor < 0.75)   // (400 + 600 × 0.5) / 1000 = 0.70 with the global prior at 400
        m.newRide()
        assertEquals(1.0, m.currentDayFactor, 1e-9)
        assertTrue(m.predictSpeed(8.0) > 3.3)
    }

    @Test
    fun `factor state survives a snapshot round trip and a legacy snapshot starts at 1`() {
        val m = trained().apply { pastWarmUp(6.0) }
        repeat(300) { m.update(3.4 * 0.6, 8.0) }
        val back = AdaptiveSpeedModel().apply { restore(m.snapshot()) }
        assertEquals(m.currentDayFactor, back.currentDayFactor, 1e-9)
        assertEquals(m.predictSpeed(8.0), back.predictSpeed(8.0), 1e-9)
        assertEquals(m.predictSpeed(0.0), back.predictSpeed(0.0), 1e-9)

        val legacy = AdaptiveSpeedModel().apply {
            restore(AdaptiveSpeedModel.Snapshot(7.0, 100, listOf(7.7, 6.0, 3.8, 3.4, 3.0), listOf(20, 20, 20, 20, 20)))
        }
        assertEquals(1.0, legacy.currentDayFactor, 1e-9)
        assertEquals(AdaptiveSpeedModel.BUCKETS, legacy.effectiveFactors().size)
    }

    private fun trainedBySurface(): AdaptiveSpeedModel = AdaptiveSpeedModel().apply {
        restore(AdaptiveSpeedModel.Snapshot(
            overallEma = 4.5, overallSamples = 100000,
            bucketEmas    = listOf(5.8, 5.8, 4.9, 3.5, 2.9, 2.5, 2.1), bucketCounts  = List(7) { 10000 },
            pavedEmas     = listOf(9.2, 6.9, 6.3, 4.5, 3.6, 2.9, 2.1), pavedCounts   = List(7) { 2000 },
            unpavedEmas   = listOf(4.7, 4.7, 3.8, 3.0, 2.75, 2.5, 2.2), unpavedCounts = List(7) { 2000 },
        ))
    }

    @Test
    fun `a slow rough descent does not slow the tarmac ridden at its usual pace`() {
        // 29/09, Pasubio: tarmac climb at the base, then the Scarubbi descent at 75% of the base
        val m = trainedBySurface().apply { pastWarmUp(4.9) }
        repeat(750) { m.update(3.6, 8.0, Surface.PAVED) }
        repeat(1200) { m.update(4.7 * 0.75, -10.0, Surface.GRAVEL) }
        assertTrue("global ${m.currentDayFactor}", m.currentDayFactor < 0.9)
        val tarmac = m.predictSpeed(-4.0, Surface.PAVED)
        assertTrue("tarmac $tarmac should stay near its base", tarmac > 6.9 * 0.95)
        val gravel = m.predictSpeed(-10.0, Surface.GRAVEL)
        assertTrue("gravel descent $gravel should be slow", gravel < 4.7 * 0.82)
        // Off tarmac the slowdown still reaches gradients not ridden yet, trail included
        val trail = m.predictSpeed(0.0, Surface.TRAIL)
        assertTrue("trail flat $trail", trail < 4.9 * 0.9)
        assertTrue(m.dayFactorForSurface(Surface.PAVED) > 0.95)
        assertTrue(m.dayFactorForSurface(Surface.GRAVEL) < 0.82)
    }

    @Test
    fun `a surface not ridden yet inherits the global factor`() {
        val m = trainedBySurface().apply { pastWarmUp(4.9) }
        repeat(600) { m.update(2.75 * 0.6, 8.0, Surface.GRAVEL) }
        assertEquals(m.currentDayFactor, m.dayFactorForSurface(Surface.PAVED), 1e-9)
        assertEquals(6.3 * m.currentDayFactor, m.predictSpeed(0.0, Surface.PAVED), 1e-9)
    }

    @Test
    fun `surface factors survive a snapshot round trip and newRide resets them`() {
        val m = trainedBySurface().apply { pastWarmUp(4.9) }
        repeat(300) { m.update(3.6 * 1.2, 8.0, Surface.PAVED) }
        repeat(300) { m.update(4.7 * 0.7, -10.0, Surface.GRAVEL) }
        val back = AdaptiveSpeedModel().apply { restore(m.snapshot()) }
        assertEquals(m.predictSpeed(8.0, Surface.PAVED), back.predictSpeed(8.0, Surface.PAVED), 1e-9)
        assertEquals(m.predictSpeed(-10.0, Surface.GRAVEL), back.predictSpeed(-10.0, Surface.GRAVEL), 1e-9)
        assertEquals(m.dayFactorForSurface(Surface.GRAVEL), back.dayFactorForSurface(Surface.GRAVEL), 1e-9)
        m.newRide()
        assertEquals(1.0, m.dayFactorForSurface(Surface.PAVED), 1e-9)
        assertEquals(1.0, m.dayFactorFor(-10.0, Surface.GRAVEL), 1e-9)
    }

    @Test
    fun `the first kilometre does not teach the factor`() {
        // 10/10: closed railway gates and the queue behind them in the first three minutes
        val m = trained()
        repeat(300) { m.update(3.0, 0.0) }          // 900 m at half the base speed
        assertEquals(1.0, m.currentDayFactor, 1e-9)
        assertTrue("base nudged, not scaled: ${m.predictSpeed(0.0)}", m.predictSpeed(0.0) > 5.9)
        repeat(300) { m.update(3.0, 0.0) }          // past the kilometre the factor learns
        assertTrue("factor ${m.currentDayFactor}", m.currentDayFactor < 0.9)
    }

    @Test
    fun `the warm-up survives a snapshot round trip`() {
        val m = trained()
        repeat(300) { m.update(3.0, 0.0) }          // 900 m
        val back = AdaptiveSpeedModel().apply { restore(m.snapshot()) }
        repeat(100) { back.update(3.0, 0.0) }       // 300 m more: past the kilometre, learning
        assertTrue("factor ${back.currentDayFactor}", back.currentDayFactor < 1.0)
    }

    @Test
    fun `an untrained model still answers through the fallback`() {
        val m = AdaptiveSpeedModel()
        assertEquals(5.0, m.predictSpeed(0.0), 1e-9)
        repeat(50) { m.update(4.0, 0.0) }
        assertTrue(m.predictSpeed(0.0) > 0.5)
    }
}
