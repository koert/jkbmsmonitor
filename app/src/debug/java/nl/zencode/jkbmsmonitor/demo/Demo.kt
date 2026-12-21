package nl.zencode.jkbmsmonitor.demo

import nl.zencode.jkbmsmonitor.bms.BatteryData
import nl.zencode.jkbmsmonitor.bms.BatterySlot
import nl.zencode.jkbmsmonitor.bms.BmsDeviceId
import nl.zencode.jkbmsmonitor.bms.LinkState

/** The demo mode exists only in debug builds; src/release has an empty counterpart of this file. */
const val DEMO_AVAILABLE = true

private const val STEP_MS = 5_000L
private const val RAMP_MS = 1_000L
private const val CELLS = 16

/** Total power in W, one value per step: small to very large (shown in kW), discharging and charging, and zero. */
private val POWER_STEPS = listOf(-80f, -350f, -1_500f, -12_350f, -80f, 0f, 60f, 900f, 18_000f, 60f)

/** After this time the demo repeats. */
val DEMO_CYCLE_MS = STEP_MS * POWER_STEPS.size

/**
 * Made-up batteries at the time [nowMs] (SystemClock.elapsedRealtime()):
 * - Demo 1: SOC from 0 to 100%, cells in balance, 60% of the power
 * - Demo 2: one cell gets lower, up to a red cell difference; 40% of the power
 * - Demo 3: not connected, then connecting, then connected without data, then connected and idle
 * - Demo 4: connected and idle; with four batteries (the maximum) the list has to scroll
 */
fun demoSlots(nowMs: Long): List<BatterySlot> {
    val t = nowMs % DEMO_CYCLE_MS
    val phase = t.toFloat() / DEMO_CYCLE_MS  // 0..1
    val power = demoPower(t)
    val link3 = when {
        phase < 0.25f -> LinkState.DISCONNECTED
        phase < 0.5f -> LinkState.CONNECTING
        phase < 0.75f -> LinkState.NO_DATA
        else -> LinkState.CONNECTED
    }
    return listOf(
        BatterySlot(device(1), LinkState.CONNECTED, data(nowMs, (phase * 101).toInt(), power * 0.6f, lowBy = 0.002f)),
        BatterySlot(device(2), LinkState.CONNECTED, data(nowMs, 55, power * 0.4f, lowBy = phase * 0.13f)),
        BatterySlot(device(3), link3, if (link3 == LinkState.CONNECTED) data(nowMs, 80, 0f, lowBy = 0.004f) else null),
        BatterySlot(device(4), LinkState.CONNECTED, data(nowMs, 80, 0f, lowBy = 0.003f)),
    )
}

/** Holds each step, after a short ramp from the previous one. */
private fun demoPower(t: Long): Float {
    val step = (t / STEP_MS).toInt()
    val to = POWER_STEPS[step]
    val from = POWER_STEPS[(step + POWER_STEPS.size - 1) % POWER_STEPS.size]
    val ramp = ((t % STEP_MS).toFloat() / RAMP_MS).coerceAtMost(1f)
    return from + (to - from) * ramp
}

private fun device(number: Int) = BmsDeviceId("00:00:00:00:00:0$number", "Demo $number")

private fun data(nowMs: Long, soc: Int, power: Float, lowBy: Float): BatteryData {
    val cells = List(CELLS) { if (it == 4) 3.285f - lowBy else 3.285f }
    val voltage = cells.sum()
    return BatteryData(
        voltage = voltage, current = power / voltage, soc = soc,
        temp1 = 15.0f, temp2 = 15.2f, cells = cells, timestampMs = nowMs,
    )
}
