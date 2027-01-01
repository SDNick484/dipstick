package io.github.sdnick484.dipstick.core.guard

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class CommandTest {
    private val sixPids = listOf(0x0C, 0x0D, 0x04, 0x05, 0x06, 0x10)

    @Test
    fun `every command the types can build is permitted`() {
        val commands: List<Command> = At.entries +
            (('0'..'9') + ('A'..'C')).map { AtTryProtocol(it) } +
            listOf(
                AtSetTimeout(1),
                AtSetTimeout(255),
                Mode01(listOf(0x0C)),
                Mode01(listOf(0x0C), 1),
                Mode01(sixPids),
                Mode02(2),
                Mode03,
                Mode06(0),
                Mode07,
                Mode09(2),
                Mode0A,
            )

        commands.forEach { assertTrue(Allowlist.permits(it.wire), it.wire) }
    }

    @Test
    fun `wire forms`() {
        assertEquals("010C0D", Mode01(listOf(0x0C, 0x0D)).wire)
        assertEquals("010C1", Mode01(listOf(0x0C), expectedReplies = 1).wire)
        assertEquals("020200", Mode02(0x02).wire)
        assertEquals("ATST19", AtSetTimeout(0x19).wire)
        assertEquals("ATTP6", AtTryProtocol('6').wire)
        assertEquals("03", Mode03.wire)
        assertEquals("0600", Mode06(0).wire)
        assertEquals("07", Mode07.wire)
        assertEquals("0902", Mode09(2).wire)
        assertEquals("0A", Mode0A.wire)
    }

    @Test
    fun `constructors reject what the grammar refuses`() {
        assertThrows<IllegalArgumentException> { Mode01(emptyList()) }
        assertThrows<IllegalArgumentException> { Mode01(sixPids + 0x11) }
        assertThrows<IllegalArgumentException> { Mode01(listOf(0x0C, 0x0D), expectedReplies = 1) }
        assertThrows<IllegalArgumentException> { Mode01(listOf(0x100)) }
        assertThrows<IllegalArgumentException> { Mode01(listOf(-1)) }
        assertThrows<IllegalArgumentException> { Mode01(listOf(0x0C), expectedReplies = 0) }
        assertThrows<IllegalArgumentException> { Mode01(listOf(0x0C), expectedReplies = 10) }
        assertThrows<IllegalArgumentException> { Mode02(-1) }
        assertThrows<IllegalArgumentException> { Mode02(0x100) }
        assertThrows<IllegalArgumentException> { Mode06(-1) }
        assertThrows<IllegalArgumentException> { Mode06(0x100) }
        assertThrows<IllegalArgumentException> { Mode09(-1) }
        assertThrows<IllegalArgumentException> { Mode09(0x100) }
        assertThrows<IllegalArgumentException> { AtSetTimeout(0) }
        assertThrows<IllegalArgumentException> { AtSetTimeout(256) }
        assertThrows<IllegalArgumentException> { AtTryProtocol('D') }
    }
}
