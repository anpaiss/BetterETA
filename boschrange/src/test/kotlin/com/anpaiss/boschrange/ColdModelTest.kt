package com.anpaiss.boschrange

import com.anpaiss.bettereta.RouteWaypoint
import com.anpaiss.bettereta.Surface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ColdModelTest {
    private val model = EnergyModel(riderKg = 84.0)
    private val pirelli = TyrePair("p", Tyre("Pirelli", "Scorpion Red Claw", "29", "2.4", "DualWALL", "Soft"),
        Tyre("Pirelli", "Scorpion Red Claw", "29", "2.4", "DualWALL", "Soft"))

    /** A valid ride that cost s [sReal] at [tempC]. */
    private fun ride(sReal: Double, tempC: Double, tyres: TyrePair? = null) = RideRecord(1L, 750.0, 1.25).apply {
        setStart(100, assumed = false)
        repeat(400) { tick(2.78, 10.0, Surface.GRAVEL, 5.0, model, tempC) }
        arrivalPct = 100 - Math.round(whMech * sReal / 750.0 * 100.0).toInt()
        this.tyres = tyres
    }

    @Test fun `the factor is flat above 15 degrees, plus 2 percent a degree below, capped`() {
        assertEquals(1.0, ColdModel.factor(25.0), 1e-9)
        assertEquals(1.20, ColdModel.factor(5.0), 1e-9)
        assertEquals(ColdModel.MAX_FACTOR, ColdModel.factor(-40.0), 1e-9)
        assertEquals(1.0, ColdModel.factor(null), 1e-9)
    }

    @Test fun `without rides the settings' s is kept on the settings' days`() {
        val f = ColdModel.fit(emptyList(), null, 1.25)
        assertEquals(1.25, f.s(null), 1e-9)
        assertEquals(1.25 / 1.06 * 1.20, f.s(5.0), 1e-9)
    }

    @Test fun `Andrea's four rides, brought to 15 degrees, the cold explains the Pirelli ride`() {
        val rides = listOf(ride(1.24, 12.4), ride(1.31, 9.3), ride(1.28, 8.2), ride(1.36, 6.2, pirelli))
        val f = ColdModel.fit(rides, pirelli, 1.25)
        assertEquals(4, f.rides)
        assertEquals(1, f.tyreRides)
        // s15 from the three rides on the other tyres only (Gemini 3.9.B.1)
        assertEquals(1.164, f.s15, 0.004)   // +1 %/°C until 7/12/2026: 1.220
        // +2 %/°C: the Pirelli at 6 °C sit where the cold puts them (with +1 %/°C they were 1-2 % above)
        assertTrue("Pirelli about 1: ${f.tyreFactor}", f.tyreFactor in 0.98..1.02)
        // at 3 °C, the cold of Palù on 6/12
        assertTrue("s at 3 °C ${f.s(3.0)}", f.s(3.0) in 1.44..1.48)
    }

    @Test fun `a ride with a stale start, nothing spent, is left out of every fit of s (18 E 4)`() {
        val good = listOf(ride(1.24, 12.4), ride(1.31, 9.3), ride(1.28, 8.2))
        val stale = RideRecord(1L, 750.0, 1.25).apply {
            setStart(36, assumed = false)
            repeat(400) { tick(2.78, 10.0, Surface.GRAVEL, 5.0, model, 8.0) }
            arrivalPct = 36
        }
        assertEquals(0.0, stale.whReal!!, 1e-9)
        assertTrue(stale.validForRegression)
        assertFalse(stale.sensibleEnergy)
        val f = ColdModel.fit(good + stale, null, 1.25)
        assertEquals(3, f.rides)
        assertEquals(ColdModel.fit(good, null, 1.25).s15, f.s15, 1e-12)
        // an s far off the physics (a typo on the arrival) is no measurement either; a normal one is
        assertFalse(ride(3.5, 8.0).sensibleEnergy)
        assertTrue(ride(1.25, 8.0).sensibleEnergy)
        // the tyre stats and the forecast's error band leave it out too
        stale.tyres = pirelli
        assertEquals(0, TyreStats.of(listOf(stale)).single().measured)
        val five = List(5) { ride(1.25, 8.0) }
        assertEquals(RangeForecast.relativeError(five), RangeForecast.relativeError(five + stale), 1e-12)
    }

    @Test fun `a wet ride costs 10 percent more and does not raise the dry days' s`() {
        val dry = listOf(ride(1.24, 12.4), ride(1.31, 9.3), ride(1.28, 8.2))
        val wet = ride(1.28 * 1.10, 8.2).apply { condition = Condition.WET }
        assertEquals(ColdModel.fit(dry + ride(1.28, 8.2), null, 1.25).s15, ColdModel.fit(dry + wet, null, 1.25).s15, 2e-3)
        val r = RideRecord(1L, 750.0, 1.25).apply { sCold = 1.30 }
        assertEquals(1.30, r.sPrior(), 1e-9)
        r.condition = Condition.WET
        assertEquals(1.43, r.sPrior(), 1e-9)
    }

    @Test fun `the PowerMore said once riding moves the start forecast to the new capacity`() {
        val r = RideRecord(1L, 750.0, 1.25).apply { setStart(100, assumed = false); ourPredStartPct = 10.3732646049028 }
        r.changeCapacity(1000.0)
        assertEquals(32.78, r.ourPredStartPct!!, 0.01)   // 7/12/2026: arrival 32 %
        assertEquals(1000.0, r.capacityWh, 1e-9)
        r.changeCapacity(1000.0)
        assertEquals(32.78, r.ourPredStartPct!!, 0.01)
    }

    @Test fun `the garage's first minutes are left out of a ride's temperature`() {
        val r = RideRecord(1L, 750.0, 1.25).apply {
            setStart(100, assumed = false)
            repeat(360) { tick(2.78, 0.0, Surface.PAVED, 5.0, model, 20.0) }   // 1800 s still warm
            repeat(360) { tick(2.78, 0.0, Surface.PAVED, 5.0, model, 4.0) }
            riderWh = 123.4
        }
        assertEquals(12.0, r.temperatureC!!, 0.1)
        assertEquals(4.0, r.temperatureRideC!!, 0.2)
        // the cold where the battery works: a warmer descent with no work does not count
        val climb = RideRecord(1L, 750.0, 1.25).apply {
            setStart(100, assumed = false)
            repeat(360) { tick(2.78, 0.0, Surface.PAVED, 5.0, model, 20.0) }
            repeat(200) { tick(2.5, 8.0, Surface.PAVED, 5.0, model, 1.0) }
            repeat(200) { tick(9.0, -8.0, Surface.PAVED, 5.0, model, 6.0) }
        }
        assertTrue("ride temperature ${climb.temperatureRideC}", climb.temperatureRideC!! < 2.0)
        val back = RideRecord.fromJson(r.toJson())
        assertEquals(r.temperatureRideC!!, back.temperatureRideC!!, 0.05)
        assertEquals(123.4, back.riderWh!!, 0.05)
        // A ride saved before: no ride temperature, no rider energy
        val old = RideRecord.fromJson(r.toJson().apply { remove("temperature_ride_c"); remove("rider_wh") })
        assertEquals(null, old.temperatureRideC)
        assertEquals(null, old.riderWh)
    }

    @Test fun `the air of a route at half its length, at the height of its climbing`() {
        // 10 km flat in the valley at 500 m, then 5 km climbing to 1500 m: the vertices thick in the valley
        val valley = (0..100).map { RouteWaypoint(46.0, 11.0 + it * 0.0013, 500.0) }
        val climb = (1..10).map { RouteWaypoint(46.0, 11.13 + it * 0.0065, 500.0 + it * 100.0) }
        val (_, lon, ele) = ColdModel.airPoint(valley + climb)!!
        assertEquals(1000.0, ele, 1.0)            // the plain mean of the vertices would say ~590 m
        assertTrue("half the length, not the middle vertex: $lon", lon > 11.09 && lon < 11.11)
        assertEquals(500.0, ColdModel.airPoint(valley)!!.third, 1e-6)
    }
}
