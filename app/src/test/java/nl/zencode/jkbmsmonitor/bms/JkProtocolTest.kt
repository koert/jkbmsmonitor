package nl.zencode.jkbmsmonitor.bms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JkProtocolTest {

    /** A cell info frame; offsets are payload offsets (frame offset - 4), shift 0 = 24S, 32 = 32S. */
    private fun cellInfoFrame(cellsMv: List<Int>, currentMa: Int, temp1: Int, temp2: Int, soc: Int, shift: Int): ByteArray {
        val f = ByteArray(JkProtocol.RESPONSE_SIZE)
        JkProtocol.RESPONSE_HEADER.copyInto(f)
        f[4] = JkProtocol.FRAME_CELL_INFO.toByte()
        fun put16(off: Int, v: Int) { f[4 + off] = v.toByte(); f[5 + off] = (v shr 8).toByte() }
        fun put32(off: Int, v: Int) { put16(off, v and 0xFFFF); put16(off + 2, (v ushr 16) and 0xFFFF) }
        cellsMv.forEachIndexed { i, mv -> put16(2 + i * 2, mv) }
        put32(114 + shift, cellsMv.sum())
        put32(122 + shift, currentMa)
        put16(126 + shift, temp1)
        put16(128 + shift, temp2)
        f[4 + 137 + shift] = soc.toByte()
        f[JkProtocol.RESPONSE_SIZE - 1] = JkProtocol.checksum(f, JkProtocol.RESPONSE_SIZE - 1).toByte()
        return f
    }

    @Test
    fun requestFrame() {
        val frame = JkProtocol.request(JkProtocol.CMD_CELL_INFO)
        assertEquals(20, frame.size)
        assertEquals(listOf(0xAA, 0x55, 0x90, 0xEB, 0x96), frame.take(5).map { it.toInt() and 0xFF })
        // checksum of AA 55 90 EB 96 = 0x310 -> 0x10
        assertEquals(0x10, frame[19].toInt() and 0xFF)
    }

    @Test
    fun parses24CellFrame() {
        val frame = cellInfoFrame(listOf(3301, 3305, 3298, 3310), -5250, 215, 230, 85, shift = 0)
        assertTrue(JkProtocol.checksumOk(frame))
        val info = JkProtocol.parseCellInfo(frame)!!
        assertEquals(4, info.cells.size)
        assertEquals(13.214f, info.voltage, 0.001f)
        assertEquals(-5.25f, info.current!!, 0.001f)
        assertEquals(85, info.soc)
        assertEquals(21.5f, info.temp1!!, 0.01f)
        assertEquals(23.0f, info.temp2!!, 0.01f)
    }

    @Test
    fun parses32CellFrame() {
        val cells = List(16) { 3300 + it }
        val frame = cellInfoFrame(cells, 12000, -55, 180, 42, shift = 32)
        val info = JkProtocol.parseCellInfo(frame)!!
        assertEquals(16, info.cells.size)
        assertEquals(cells.sum() / 1000f, info.voltage, 0.001f)
        assertEquals(12.0f, info.current!!, 0.001f)
        assertEquals(42, info.soc)
        assertEquals(-5.5f, info.temp1!!, 0.01f)
        assertEquals(18.0f, info.temp2!!, 0.01f)
    }

    @Test
    fun ignoresOtherFrames() {
        val frame = cellInfoFrame(listOf(3300), 0, 200, 200, 50, shift = 0)
        frame[4] = JkProtocol.FRAME_DEVICE_INFO.toByte()
        assertNull(JkProtocol.parseCellInfo(frame))
    }

    @Test
    fun assemblesFramesFromNotifications() {
        val frame = cellInfoFrame(listOf(3300, 3300, 3300, 3300), 0, 200, 200, 50, shift = 0)
        val assembler = FrameAssembler()
        // Garbage before the frame, then the frame in 20-byte notifications, then half a second frame
        assertTrue(assembler.add(byteArrayOf(1, 2, 3)).isEmpty())
        val stream = frame + frame.copyOf(150)
        val frames = stream.toList().chunked(20).flatMap { assembler.add(it.toByteArray()) }
        assertEquals(1, frames.size)
        assertTrue(frames[0].contentEquals(frame))
        // The rest of the second frame completes it
        val second = assembler.add(frame.copyOfRange(150, 300))
        assertEquals(1, second.size)
        assertTrue(second[0].contentEquals(frame))
    }
}
