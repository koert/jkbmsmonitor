package nl.zencode.jkbmsmonitor.bms

/** Identifies one JK BMS: its BLE address (the identity) and its advertised name (for display). */
data class BmsDeviceId(
    val address: String,  // "C8:47:8C:12:A4:01"
    val name: String,     // advertised name, e.g. "Accu 1"
)

/** A JK BMS seen by the BLE scan. */
data class FoundBms(
    val id: BmsDeviceId,
    val rssi: Int,         // dBm of the last advertisement
    val lastSeenMs: Long,  // SystemClock.elapsedRealtime() of the last advertisement
)

/** Live values of one battery, from one cell info frame (merged with the previous ones). */
data class BatteryData(
    val voltage: Float,      // V
    val current: Float,      // A, positive = charging
    val soc: Int,            // %
    val temp1: Float?,       // °C, null = not found
    val temp2: Float?,
    val cells: List<Float>,  // V, one per cell in series
    val timestampMs: Long,   // SystemClock.elapsedRealtime() of the last frame
) {
    val power: Float get() = voltage * current  // W, positive = charging
    val cellDiff: Float get() = if (cells.isEmpty()) 0f else cells.max() - cells.min()
}

/** NO_DATA = connected, but the BMS sends no cell info. */
enum class LinkState {
    DISCONNECTED, CONNECTING, CONNECTED, NO_DATA;

    val isConnected: Boolean get() = this == CONNECTED || this == NO_DATA
}

/** One monitored battery: its BMS, the state of the BLE link and its latest values. */
data class BatterySlot(
    val device: BmsDeviceId,
    val link: LinkState = LinkState.DISCONNECTED,
    val data: BatteryData? = null,
)
