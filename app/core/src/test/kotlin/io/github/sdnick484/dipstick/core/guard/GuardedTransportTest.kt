package io.github.sdnick484.dipstick.core.guard

import io.github.sdnick484.dipstick.core.testing.FakeTransport
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class GuardedTransportTest {
    @Test
    fun `a refused wire writes nothing`() = runTest {
        val fake = FakeTransport()
        val guard = GuardedTransport(fake)
        assertThrows<RefusedCommandException> { guard.sendWire("04") }
        assertEquals(emptyList<String>(), fake.written)
    }

    @Test
    fun `a permitted command is written with one carriage return`() = runTest {
        val fake = FakeTransport()
        GuardedTransport(fake).send(Mode01(listOf(0x0C)))
        assertEquals(listOf("010C\r"), fake.written)
    }
}
