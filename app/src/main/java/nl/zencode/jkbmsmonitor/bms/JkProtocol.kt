package nl.zencode.jkbmsmonitor.bms

import java.util.UUID
import kotlin.math.abs

/**
 * JK BMS BLE protocol (JK02 frames), as in syssi/esphome-jk-bms (jk_bms_ble) and the batmon5
 * firmware (components/jk_bms):
 *   request:  AA 55 90 EB cmd len value(4) padding(9) checksum   (20 bytes)
 *   response: 55 AA EB 90 type counter payload checksum          (300 bytes, split over several
 *             notifications)
 * checksum = sum of all preceding bytes, modulo 256.
 */
object JkProtocol {
    val SERVICE_UUID: UUID = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
    val CHAR_UUID: UUID = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")  // notify + write
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    const val CMD_CELL_INFO: Int = 0x96
    const val CMD_DEVICE_INFO: Int = 0x97

    const val REQUEST_SIZE = 20
    const val RESPONSE_SIZE = 300
    private const val PAYLOAD_SIZE = RESPONSE_SIZE - 5  // without header and checksum

    // Response frame type, byte 4 of the frame (payload[0]); byte 5 is a frame counter
    const val FRAME_SETTINGS = 0x01
    const val FRAME_CELL_INFO = 0x02
    const val FRAME_DEVICE_INFO = 0x03

    private val REQUEST_HEADER = byteArrayOf(0xAA.toByte(), 0x55, 0x90.toByte(), 0xEB.toByte())
    val RESPONSE_HEADER = byteArrayOf(0x55, 0xAA.toByte(), 0xEB.toByte(), 0x90.toByte())

    // Temperatures outside this range are treated as "not found"
    private const val TEMP_VALID_MIN = -40f
    private const val TEMP_VALID_MAX = 85f

    fun checksum(data: ByteArray, len: Int): Int {
        var sum = 0
        for (i in 0 until len) sum += data[i].toInt() and 0xFF
        return sum and 0xFF
    }

    /** A request frame for [cmd] (CMD_DEVICE_INFO or CMD_CELL_INFO). */
    fun request(cmd: Int): ByteArray {
        val frame = ByteArray(REQUEST_SIZE)
        REQUEST_HEADER.copyInto(frame)
        frame[4] = cmd.toByte()
        // frame[5] (length) and [6..9] (value) stay 0, [10..18] are padding
        frame[REQUEST_SIZE - 1] = checksum(frame, REQUEST_SIZE - 1).toByte()
        return frame
    }

    fun frameType(frame: ByteArray): Int = frame[4].toInt() and 0xFF

    fun checksumOk(frame: ByteArray): Boolean =
        checksum(frame, RESPONSE_SIZE - 1) == (frame[RESPONSE_SIZE - 1].toInt() and 0xFF)

    private fun u8(p: ByteArray, off: Int) = p[off].toInt() and 0xFF
    private fun u16(p: ByteArray, off: Int) = u8(p, off) or (u8(p, off + 1) shl 8)
    private fun s16(p: ByteArray, off: Int) = u16(p, off).toShort().toInt()
    private fun u32(p: ByteArray, off: Int): Long =
        (u16(p, off).toLong() or (u16(p, off + 2).toLong() shl 16))
    private fun s32(p: ByteArray, off: Int): Int = u32(p, off).toInt()

    fun validTemp(t: Float?): Boolean = t != null && t >= TEMP_VALID_MIN && t <= TEMP_VALID_MAX

    /** The values of one cell info frame. SOC and current are null when the frame has none. */
    data class CellInfo(
        val voltage: Float,
        val current: Float?,
        val soc: Int?,
        val temp1: Float?,
        val temp2: Float?,
        val cells: List<Float>,
    )

    /**
     * Parses a 300-byte cell info frame (type FRAME_CELL_INFO). Returns null for other frames.
     *
     * The esphome jk_bms_ble JK02 cell info frame comes in a 24-cell (JK02_24S) and a 32-cell
     * (JK02_32S) variant. Cell voltages are uint16 mV from payload[2], 24 or 32 of them; unused
     * cells read 0, so the cell count is the number of leading cells with a voltage. In the 32-cell
     * variant everything after the cells is shifted by 32 bytes (payload offset = frame offset - 4):
     *   pack voltage  uint32 mV   payload 114 / 146
     *   current       int32  mA   payload 122 / 154  (positive = charging)
     *   temperature 1 int16 0.1°C payload 126 / 158
     *   temperature 2 int16 0.1°C payload 128 / 160
     *   SOC           uint8  %    payload 137 / 169
     * The variant is the one whose pack voltage matches the sum of its cell voltages.
     */
    fun parseCellInfo(frame: ByteArray): CellInfo? {
        if (frame.size < RESPONSE_SIZE || frameType(frame) != FRAME_CELL_INFO) return null
        val p = frame.copyOfRange(RESPONSE_HEADER.size, RESPONSE_HEADER.size + PAYLOAD_SIZE)

        var cells: List<Float> = emptyList()
        var shift = -1  // variant not identified
        for ((maxCells, variantShift) in listOf(24 to 0, 32 to 32)) {
            // Stop at the first cell without a plausible voltage (0 = unused; reading past the
            // last cell of a 24-cell frame hits other fields)
            val v = ArrayList<Float>(maxCells)
            while (v.size < maxCells) {
                val cv = u16(p, 2 + v.size * 2) * 0.001f
                if (cv < 1.0f || cv > 5.0f) break
                v.add(cv)
            }
            if (variantShift == 0) cells = v  // fallback when no variant matches: the 24-cell layout
            val packV = u32(p, 114 + variantShift) * 0.001f
            if (v.isNotEmpty() && abs(packV - v.sum()) < 0.5f) {
                cells = v
                shift = variantShift
                break
            }
        }

        var current: Float? = null
        if (shift >= 0) {
            val c = s32(p, 122 + shift) * 0.001f
            if (c in -500f..500f) current = c
        }

        // SOC: payload[137] (24-cell) or [169] (32-cell); payload[20] is usually a 0 placeholder
        fun socAt(off: Int): Int? = u8(p, off).takeIf { it in 1..100 }
        val soc = (if (shift >= 0) socAt(137 + shift) else null)
            ?: socAt(137)
            ?: socAt(169)
            ?: if (cells.size <= 9) socAt(20) else null  // payload[20] is a cell voltage from 10 cells on

        // Temperatures: at their esphome offsets; when those don't hold plausible values, search
        // backwards from the end of the frame like the batmon5 firmware does
        var temps = if (shift >= 0) {
            listOf(s16(p, 126 + shift) * 0.1f, s16(p, 128 + shift) * 0.1f).filter { validTemp(it) }
        } else {
            emptyList()
        }
        if (temps.size < 2) temps = searchTemps(p)

        return CellInfo(
            voltage = cells.sum(),
            current = current,
            soc = soc,
            temp1 = temps.getOrNull(0),
            temp2 = temps.getOrNull(1),
            cells = cells,
        )
    }

    /** Up to two plausible temperatures, searched backwards from the end of the payload. */
    private fun searchTemps(p: ByteArray): List<Float> {
        val found = ArrayList<Float>(2)
        fun search(int16: Boolean, minT: Float, maxT: Float) {
            var off = p.size - (if (int16) 2 else 1)
            while (off >= 22 && found.size < 2) {
                val t = if (int16) s16(p, off) * 0.1f else u8(p, off).toByte() - 40f
                if (t in minT..maxT) found.add(t)
                off--
            }
        }
        search(true, 15f, 45f)
        search(true, 10f, 50f)
        search(false, 10f, 50f)
        return found
    }
}

/** Collects notification bytes and returns every complete 300-byte response frame. */
class FrameAssembler {
    private val buffer = ByteArray(1024)
    private var length = 0

    fun add(data: ByteArray): List<ByteArray> {
        if (length + data.size > buffer.size) length = 0  // overflow: start over
        if (data.size > buffer.size) return emptyList()
        data.copyInto(buffer, length)
        length += data.size

        val frames = ArrayList<ByteArray>()
        val header = JkProtocol.RESPONSE_HEADER
        while (length >= header.size) {
            // Drop everything before the response header (the last 3 bytes are kept when there is
            // none: they may be the start of a header)
            var start = 0
            while (start + 3 < length && !headerAt(start, header)) start++
            if (start > 0) {
                buffer.copyInto(buffer, 0, start, length)
                length -= start
            }
            if (length < JkProtocol.RESPONSE_SIZE) break  // frame not complete yet
            frames.add(buffer.copyOf(JkProtocol.RESPONSE_SIZE))
            buffer.copyInto(buffer, 0, JkProtocol.RESPONSE_SIZE, length)
            length -= JkProtocol.RESPONSE_SIZE
        }
        return frames
    }

    fun reset() {
        length = 0
    }

    private fun headerAt(pos: Int, header: ByteArray): Boolean {
        for (i in header.indices) if (buffer[pos + i] != header[i]) return false
        return true
    }
}
