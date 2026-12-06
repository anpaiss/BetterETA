package com.anpaiss.bettereta

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnitsTest {

    @After fun metric() { Units.set(distance = false, elevation = false) }

    @Test fun `metric by default`() {
        assertEquals("33.5 km", Units.km1(33_500.0))
        assertEquals("1235 m", Units.elevation(1235.0))
        assertEquals("+120 m", Units.elevationSigned(120.4))
        assertEquals("-35 m", Units.elevationSigned(-35.0))
        assertEquals(36.0, Units.speed(10.0), 1e-9)
        assertEquals("km/h", Units.speedUnit())
    }

    @Test fun `miles, feet and mph`() {
        Units.set(distance = true, elevation = true)
        assertEquals("20.8 mi", Units.km1(33_500.0))
        assertEquals("20.8", Units.km1Value(33_500.0))
        assertEquals("4052 ft", Units.elevation(1235.0))
        assertEquals("+394 ft", Units.elevationSigned(120.0))
        assertEquals("-115 ft", Units.elevationSigned(-35.0))
        assertEquals(22.37, Units.speed(10.0), 0.01)
        assertEquals("mph", Units.speedUnit())
    }

    @Test fun `distance and elevation follow their own setting`() {
        assertTrue(Units.set(distance = true, elevation = false))
        assertEquals("20.8 mi", Units.km1(33_500.0))
        assertEquals("1235 m", Units.elevation(1235.0))
        assertFalse(Units.set(distance = true, elevation = false))   // no change
        Units.set(distance = false, elevation = true)
        assertEquals("33.5 km", Units.km1(33_500.0))
        assertEquals("ft", Units.elevationUnit())
    }
}
