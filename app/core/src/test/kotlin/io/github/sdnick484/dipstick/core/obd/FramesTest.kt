package io.github.sdnick484.dipstick.core.obd

import io.github.sdnick484.dipstick.core.obd.HeaderKind.CAN_11
import io.github.sdnick484.dipstick.core.obd.HeaderKind.CAN_29
import io.github.sdnick484.dipstick.core.obd.HeaderKind.LEGACY
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class FramesTest {

    private val rpm = listOf(0x41, 0x0C, 0x1A, 0xF8)

    private fun messages(vararg messages: EcuMessage): Parsed = Parsed.Messages(messages.toList())

    private fun assertMalformed(kind: HeaderKind, offending: String, vararg lines: String) {
        val parsed = parseData(lines.toList(), kind)
        assertEquals(Parsed.Malformed::class, parsed::class, "${lines.toList()} gave $parsed")
        assertEquals(offending, (parsed as Parsed.Malformed).line, "${lines.toList()}")
    }

    private fun assertMalformed(kind: HeaderKind, line: String) = assertMalformed(kind, line, line)

    @Test
    fun `a single frame`() {
        assertEquals(messages(EcuMessage("7E8", rpm)), parseData(listOf("7E8 04 41 0C 1A F8"), CAN_11))
    }

    @Test
    fun `a single frame with spaces off`() {
        assertEquals(messages(EcuMessage("7E8", rpm)), parseData(listOf("7E804410C1AF8"), CAN_11))
    }

    @Test
    fun `lowercase hex parses and the ECU is upper case`() {
        assertEquals(messages(EcuMessage("7E8", rpm)), parseData(listOf("7e8 04 41 0c 1a f8"), CAN_11))
    }

    @Test
    fun `padding after the stated length is dropped`() {
        assertEquals(messages(EcuMessage("7E8", rpm)), parseData(listOf("7E8 04 41 0C 1A F8 00 00 00"), CAN_11))
    }

    @Test
    fun `no lines give no messages`() {
        assertEquals(messages(), parseData(emptyList(), CAN_11))
    }

    @Test
    fun `two ECUs give two messages in order`() {
        assertEquals(
            messages(
                EcuMessage("7E8", listOf(0x41, 0x00, 0xBE, 0x3F, 0xA8, 0x13)),
                EcuMessage("7E9", listOf(0x41, 0x00, 0x98, 0x18, 0x80, 0x01)),
            ),
            parseData(listOf("7E8 06 41 00 BE 3F A8 13", "7E9 06 41 00 98 18 80 01"), CAN_11),
        )
    }

    @Test
    fun `a multi-frame message is reassembled`() {
        assertEquals(
            messages(EcuMessage("7E8", listOf(0x43, 0x03, 0x01, 0x43, 0x01, 0x96, 0x02, 0x34))),
            parseData(listOf("7E8 10 08 43 03 01 43 01 96", "7E8 21 02 34 00 00 00 00 00"), CAN_11),
        )
    }

    @Test
    fun `interleaved frames are kept per ECU and ordered by first line`() {
        assertEquals(
            messages(
                EcuMessage("7E8", listOf(0x41, 0x0C, 0x1A, 0xF8, 0x0D, 0x3C, 0x05, 0x7B, 0x04, 0x80)),
                EcuMessage("7E9", rpm),
            ),
            parseData(
                listOf("7E8 10 0A 41 0C 1A F8 0D 3C", "7E9 04 41 0C 1A F8", "7E8 21 05 7B 04 80 00 00 00"),
                CAN_11,
            ),
        )
    }

    @Test
    fun `the sequence number wraps from 2F to 20`() {
        val total = 6 + 16 * 7
        val data = List(total) { it }
        val first = "7E8 10 %02X ".format(total) + hex(data.take(6))
        val rest = data.drop(6).chunked(7).mapIndexed { i, chunk -> "7E8 2%X ".format((i + 1) % 16) + hex(chunk) }
        assertEquals("7E8 20", rest.last().take(6))

        assertEquals(messages(EcuMessage("7E8", data)), parseData(listOf(first) + rest, CAN_11))
    }

    private fun hex(bytes: List<Int>) = bytes.joinToString(" ") { "%02X".format(it) }

    @Test
    fun `one ECU may send a second message after its first is complete`() {
        assertEquals(
            messages(EcuMessage("7E8", listOf(0x7F, 0x01, 0x78)), EcuMessage("7E8", rpm)),
            parseData(listOf("7E8 03 7F 01 78", "7E8 04 41 0C 1A F8"), CAN_11),
        )
    }

    @Test
    fun `a 29-bit header`() {
        assertEquals(messages(EcuMessage("18DAF110", rpm)), parseData(listOf("18DAF110 04 41 0C 1A F8"), CAN_29))
    }

    @Test
    fun `a legacy line`() {
        assertEquals(messages(EcuMessage("10", rpm)), parseData(listOf("48 6B 10 41 0C 1A F8 2A"), LEGACY))
    }

    @Test
    fun `legacy lines are not joined`() {
        assertEquals(
            messages(EcuMessage("10", listOf(0x43, 0x01)), EcuMessage("10", listOf(0x43, 0x02))),
            parseData(listOf("486B104301AA", "486B104302BB"), LEGACY),
        )
    }

    @Test
    fun `a legacy line needs a header, data, and a checksum`() {
        assertEquals(messages(EcuMessage("10", listOf(0x41))), parseData(listOf("48 6B 10 41 2A"), LEGACY))
        assertMalformed(LEGACY, "48 6B 10 2A")
        assertMalformed(LEGACY, "48 6B 10 41 2A F")
    }

    @Test
    fun `flow control is ignored`() {
        assertEquals(
            messages(EcuMessage("7E8", rpm)),
            parseData(listOf("7E8 30 00 00", "7E8 04 41 0C 1A F8"), CAN_11),
        )
    }

    @Test
    fun `a cut line is malformed`() = assertMalformed(CAN_11, "7E8 04 41 0C 1A")

    @Test
    fun `half a byte is malformed`() = assertMalformed(CAN_11, "7E8 04 41 0C 1A F")

    @Test
    fun `lines merged by a lost line break are malformed`() {
        assertMalformed(CAN_11, "7E8 10 14 49 02 01 52 45 41 7E8 21 4C 56 31 4E 31 32 33 7E8 22 34 35 36 37 38 39 30")
    }

    @Test
    fun `single frames merged onto one line are malformed`() {
        assertMalformed(CAN_11, "7E8 04 41 0C 1A F8 7E8 03 41 0D 3C 7E8 03 41 05 7B")
    }

    @Test
    fun `a non-hex character is malformed`() {
        assertMalformed(CAN_11, "7E8 04 41 0C 1A FG")
        assertMalformed(CAN_11, "7G8 04 41 0C 1A F8")
    }

    @Test
    fun `a line with no PCI byte is malformed`() {
        assertMalformed(CAN_11, "")
        assertMalformed(CAN_11, "7E8")
        assertMalformed(CAN_29, "18DAF110")
    }

    @Test
    fun `a single frame length of 0 or more than 7 is malformed`() {
        assertMalformed(CAN_11, "7E8 00 41 0C 1A F8")
        assertMalformed(CAN_11, "7E8 08 41 0C 1A F8 00 00 00 00")
    }

    @Test
    fun `an unknown PCI type is malformed`() = assertMalformed(CAN_11, "7E8 40 00 00")

    @Test
    fun `a first frame with a total below 8 is malformed`() {
        // Its own six bytes are the whole message, so nothing else is wrong with the first of these.
        assertMalformed(CAN_11, "7E8 10 06 43 03 01 43 01 96")
        assertMalformed(CAN_11, "7E8 10 07 43 03 01 43 01 96")
    }

    @Test
    fun `a message longer than 255 bytes is reassembled`() {
        val data = List(0x1FF) { it % 256 }
        val rest = data.drop(6).chunked(7).mapIndexed { i, chunk -> "7E8 2%X ".format((i + 1) % 16) + hex(chunk) }
        assertEquals(
            messages(EcuMessage("7E8", data)),
            parseData(listOf("7E8 11 FF " + hex(data.take(6))) + rest, CAN_11),
        )
    }

    @Test
    fun `a cut first frame is malformed`() {
        assertMalformed(CAN_11, "7E8 10")
        assertMalformed(CAN_11, "7E8 10 08 43 03", "7E8 10 08 43 03", "7E8 21 01 43 01 96 02 34 00")
    }

    @Test
    fun `a cut continuation frame is malformed`() {
        val cut = "7E8 21 02 34"
        assertMalformed(CAN_11, cut, "7E8 10 14 49 02 01 00 00 00", cut, "7E8 22 00 00 00 00 00 00 00")
    }

    @Test
    fun `a continuation that never arrives is malformed at the first line`() {
        val first = "7E8 10 08 43 03 01 43 01 96"
        assertMalformed(CAN_11, first, "7E9 04 41 0C 1A F8", first)
    }

    @Test
    fun `a continuation with no start is malformed`() = assertMalformed(CAN_11, "7E8 21 02 34 00 00 00 00 00")

    @Test
    fun `a continuation out of sequence is malformed`() {
        val wrong = "7E8 22 02 34 00 00 00 00 00"
        assertMalformed(CAN_11, wrong, "7E8 10 08 43 03 01 43 01 96", wrong)
    }

    @Test
    fun `a continuation after the message is complete is malformed`() {
        val extra = "7E8 22 00 00 00 00 00 00 00"
        assertMalformed(CAN_11, extra, "7E8 10 08 43 03 01 43 01 96", "7E8 21 02 34 00 00 00 00 00", extra)
    }

    @Test
    fun `a new message from an ECU whose last one is incomplete is malformed`() {
        val first = "7E8 10 08 43 03 01 43 01 96"
        val rest = "7E8 21 02 34 00 00 00 00 00"
        assertMalformed(CAN_11, first, first, "7E8 04 41 0C 1A F8", rest)
        assertMalformed(CAN_11, first, first, "7E8 10 08 43 03 01 43 01 97", rest)
    }
}
