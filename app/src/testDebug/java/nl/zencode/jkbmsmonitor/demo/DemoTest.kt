package nl.zencode.jkbmsmonitor.demo

import nl.zencode.jkbmsmonitor.bms.LinkState
import nl.zencode.jkbmsmonitor.ui.CELL_DIFF_ALARM
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoTest {
    private val cycle = (0 until DEMO_CYCLE_MS step 100).map { demoSlots(it) }

    @Test
    fun showsChargingDischargingAndHighPower() {
        val power = cycle.map { slots -> slots.sumOf { (it.data?.power ?: 0f).toDouble() } }
        assertEquals(-12_350.0, power.min(), 1.0)
        assertEquals(18_000.0, power.max(), 1.0)
        assertTrue(power.any { it in -99.0..-50.0 })
        assertTrue(power.any { it in 50.0..99.0 })
    }

    @Test
    fun showsEveryLinkStateAndTheWholeValueRange() {
        assertEquals(LinkState.entries.toSet(), cycle.map { it[2].link }.toSet())
        assertTrue(cycle.any { it[1].data!!.cellDiff >= CELL_DIFF_ALARM })
        val soc = cycle.map { it[0].data!!.soc }
        assertEquals(0, soc.min())
        assertEquals(100, soc.max())
    }
}
