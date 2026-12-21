package nl.zencode.jkbmsmonitor.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatPowerTest {
    /** The decimal separator depends on the locale. */
    private fun format(w: Float) = formatPower(w).replace(',', '.')

    @Test
    fun wattsUpTo9999() {
        assertEquals("0 W", format(0f))
        assertEquals("−80 W", format(-80f))
        assertEquals("+9999 W", format(9_999f))
        assertEquals("−9999 W", format(-9_999.4f))
    }

    @Test
    fun kilowattsWithTwoDecimalsAbove9999() {
        assertEquals("+10.00 kW", format(9_999.6f))
        assertEquals("+10.00 kW", format(10_000f))
        assertEquals("−12.35 kW", format(-12_350f))
        assertEquals("+18.00 kW", format(18_000f))
    }
}
