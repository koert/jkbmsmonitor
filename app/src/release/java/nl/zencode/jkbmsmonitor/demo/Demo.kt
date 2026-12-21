package nl.zencode.jkbmsmonitor.demo

import nl.zencode.jkbmsmonitor.bms.BatterySlot

/** No demo mode in release builds; see src/debug. */
const val DEMO_AVAILABLE = false

@Suppress("UNUSED_PARAMETER")  // same signature as in src/debug
fun demoSlots(nowMs: Long): List<BatterySlot> = emptyList()
