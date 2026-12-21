package nl.zencode.jkbmsmonitor.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PowerScaleTest {

    @Test
    fun startsAt100W() {
        assertEquals(100, MIN_POWER_SCALE)
        assertEquals(100, powerScale(MIN_POWER_SCALE, 0f))
        assertEquals(100, powerScale(MIN_POWER_SCALE, -100f))
    }

    @Test
    fun growsToFitEitherSign() {
        assertEquals(200, powerScale(100, 101f))
        assertEquals(500, powerScale(100, -350f))
        assertEquals(5_000, powerScale(100, -2_400f))
        assertEquals(50_000, powerScale(100, 80_000f))  // beyond the largest scale
    }

    @Test
    fun shrinksOnlyWellBelowTheSmallerScale() {
        assertEquals(200, powerScale(200, 95f))
        assertEquals(200, powerScale(200, -80f))
        assertEquals(100, powerScale(200, -79f))
        assertEquals(1_000, powerScale(1_000, 450f))
        assertEquals(100, powerScale(5_000, 10f))
        assertEquals(200, powerScale(5_000, 90f))
        assertEquals(50_000, powerScale(50_000, -60_000f))
    }
}
