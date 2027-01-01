package io.github.sdnick484.dipstick.core.obd

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ProtocolTest {

    @Test
    fun `protocol numbers map to header kinds`() {
        assertEquals(HeaderKind.CAN_11, headerKindOf("A6"))
        assertEquals(HeaderKind.CAN_29, headerKindOf("7"))
        assertEquals(HeaderKind.LEGACY, headerKindOf("2"))
        assertNull(headerKindOf("?"))
    }

    @Test
    fun `every known protocol number maps with or without the automatic prefix`() {
        val expected = mapOf(
            "1" to HeaderKind.LEGACY,
            "2" to HeaderKind.LEGACY,
            "3" to HeaderKind.LEGACY,
            "4" to HeaderKind.LEGACY,
            "5" to HeaderKind.LEGACY,
            "6" to HeaderKind.CAN_11,
            "7" to HeaderKind.CAN_29,
            "8" to HeaderKind.CAN_11,
            "9" to HeaderKind.CAN_29,
        )
        for ((number, kind) in expected) {
            assertEquals(kind, headerKindOf(number), number)
            assertEquals(kind, headerKindOf("A$number"), "A$number")
        }
    }

    @Test
    fun `input is trimmed and case does not matter`() {
        assertEquals(HeaderKind.CAN_11, headerKindOf(" a6\r"))
    }

    @Test
    fun `user CAN, J1939, and junk have no header kind`() {
        for (text in listOf("", "0", "A0", "A", "AA", "B", "AB", "C", "AC", "66", "AA6")) {
            assertNull(headerKindOf(text), text)
        }
    }
}
