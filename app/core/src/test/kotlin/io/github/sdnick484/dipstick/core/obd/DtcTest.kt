package io.github.sdnick484.dipstick.core.obd

import io.github.sdnick484.dipstick.core.obd.HeaderKind.CAN_11
import io.github.sdnick484.dipstick.core.obd.HeaderKind.CAN_29
import io.github.sdnick484.dipstick.core.obd.HeaderKind.LEGACY
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class DtcTest {

    private fun decode(kind: HeaderKind, vararg bytes: Int) = decodeDtcs(EcuMessage("7E8", bytes.toList()), kind)

    @Test
    fun `stored codes on CAN`() {
        val expected = listOf("P0143", "P0196", "P0234")
        assertEquals(expected, decode(CAN_11, 0x43, 0x03, 0x01, 0x43, 0x01, 0x96, 0x02, 0x34))
        assertEquals(expected, decode(CAN_29, 0x43, 0x03, 0x01, 0x43, 0x01, 0x96, 0x02, 0x34))
    }

    @Test
    fun `bytes past the count are ignored on CAN`() {
        assertEquals(listOf("P0143"), decode(CAN_11, 0x43, 0x01, 0x01, 0x43, 0x00, 0x00))
    }

    @Test
    fun `no codes`() {
        assertEquals(emptyList<String>(), decode(CAN_11, 0x43, 0x00))
        assertEquals(emptyList<String>(), decode(LEGACY, 0x43, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00))
    }

    @Test
    fun `pending codes on legacy, padding dropped`() {
        assertEquals(listOf("C0123", "U0123"), decode(LEGACY, 0x47, 0x41, 0x23, 0xC1, 0x23, 0x00, 0x00))
    }

    @Test
    fun `permanent codes`() {
        assertEquals(listOf("B0123"), decode(CAN_11, 0x4A, 0x01, 0x81, 0x23))
    }

    @Test
    fun `hex digits are upper case`() {
        assertEquals(listOf("P3ABF"), decode(CAN_11, 0x43, 0x01, 0x3A, 0xBF))
    }

    @Test
    fun `anything else is null`() {
        assertNull(decode(CAN_11, 0x41, 0x0C, 0x1A, 0xF8), "not a trouble code reply")
        assertNull(decode(CAN_11), "empty")
        assertNull(decode(CAN_11, 0x43), "no count")
        assertNull(decode(CAN_11, 0x43, 0x02, 0x01, 0x43), "fewer codes than counted")
        assertNull(decode(CAN_11, 0x43, 0x01, 0x01), "half a code")
        assertNull(decode(LEGACY, 0x43, 0x01, 0x43, 0x01), "leftover byte")
    }
}
