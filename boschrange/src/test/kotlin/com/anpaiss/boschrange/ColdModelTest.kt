package com.anpaiss.boschrange

import com.anpaiss.bettereta.Surface
import org.junit.Assert.assertEquals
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

    @Test fun `the factor is flat above 15 degrees, plus 1 percent a degree below, capped`() {
        assertEquals(1.0, ColdModel.factor(25.0), 1e-9)
        assertEquals(1.10, ColdModel.factor(5.0), 1e-9)
        assertEquals(ColdModel.MAX_FACTOR, ColdModel.factor(-40.0), 1e-9)
        assertEquals(1.0, ColdModel.factor(null), 1e-9)
    }

    @Test fun `without rides the settings' s is kept on the settings' days`() {
        val f = ColdModel.fit(emptyList(), null, 1.25)
        assertEquals(1.25, f.s(null), 1e-9)
        assertEquals(1.25 / 1.03 * 1.10, f.s(5.0), 1e-9)
    }

    @Test fun `Andrea's four rides, brought to 15 degrees, and the Pirelli a little above`() {
        val rides = listOf(ride(1.24, 12.4), ride(1.31, 9.3), ride(1.28, 8.2), ride(1.36, 6.2, pirelli))
        val f = ColdModel.fit(rides, pirelli, 1.25)
        assertEquals(4, f.rides)
        assertEquals(1, f.tyreRides)
        assertEquals(1.225, f.s15, 0.01)
        assertTrue("Pirelli above 1: ${f.tyreFactor}", f.tyreFactor in 1.0..1.02)
        // at 3 °C, the cold of Palù on 6/12
        assertTrue("s at 3 °C ${f.s(3.0)}", f.s(3.0) in 1.36..1.40)
    }
}
