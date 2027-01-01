package io.github.sdnick484.dipstick.core.obd

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PidsTest {

    private fun assertDecodes(pid: Int, raw: List<Int>, expected: Double) {
        assertEquals(expected, Pids.all.getValue(pid).decode(raw), 0.001, "PID $pid of $raw")
    }

    private fun message(vararg bytes: Int) = EcuMessage("7E8", bytes.toList())

    @Test
    fun `each formula`() {
        assertDecodes(0x04, listOf(0x80), 50.196)
        assertDecodes(0x05, listOf(0x7B), 83.0)
        assertDecodes(0x05, listOf(0x00), -40.0)
        assertDecodes(0x06, listOf(0x80), 0.0)
        assertDecodes(0x06, listOf(0x00), -100.0)
        assertDecodes(0x06, listOf(0x8A), 7.8125)
        assertDecodes(0x07, listOf(0x8A), 7.8125)
        assertDecodes(0x08, listOf(0x8A), 7.8125)
        assertDecodes(0x09, listOf(0x8A), 7.8125)
        assertDecodes(0x0B, listOf(0x20), 32.0)
        assertDecodes(0x0C, listOf(0x1A, 0xF8), 1726.0)
        assertDecodes(0x0D, listOf(0x3C), 60.0)
        assertDecodes(0x0F, listOf(0x41), 25.0)
        assertDecodes(0x10, listOf(0x01, 0xF4), 5.0)
        assertDecodes(0x11, listOf(0x33), 20.0)
        assertDecodes(0x1F, listOf(0x01, 0x2C), 300.0)
        assertDecodes(0x21, listOf(0x12, 0x34), 4660.0)
        assertDecodes(0x31, listOf(0x12, 0x34), 4660.0)
        assertDecodes(0x33, listOf(0x65), 101.0)
        assertDecodes(0x42, listOf(0x37, 0xDC), 14.3)
        assertDecodes(0x46, listOf(0x3C), 20.0)
        assertDecodes(0x03, listOf(0x02, 0x00), 2.0)
        assertDecodes(0x01, listOf(0x83, 0x07, 0xE5, 0x00), 3.0)
    }

    @Test
    fun `data lengths are J1979's`() {
        val expected = listOf(0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0B, 0x0D, 0x0F, 0x11, 0x33, 0x46)
            .associateWith { 1 } +
            listOf(0x03, 0x0C, 0x10, 0x1F, 0x21, 0x31, 0x42).associateWith { 2 } +
            (0x01 to 4)
        assertEquals(expected, Pids.all.mapValues { it.value.length })
        assertTrue(Pids.all.all { (pid, spec) -> spec.pid == pid })
    }

    @Test
    fun `the polling lists`() {
        assertEquals(listOf(0x0C, 0x0D), Pids.fast)
        assertEquals(
            listOf(0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0B, 0x0F, 0x10, 0x11, 0x03, 0x1F, 0x33, 0x42, 0x46),
            Pids.slow,
        )
        assertEquals(listOf(0x01, 0x21, 0x31), Pids.oncePerTrip)
        assertTrue((Pids.fast + Pids.slow + Pids.oncePerTrip).all { it in Pids.all })
    }

    @Test
    fun `supported PID bitmaps`() {
        assertEquals(
            setOf(
                0x01, 0x03, 0x04, 0x05, 0x06, 0x07, 0x0B, 0x0C, 0x0D,
                0x0E, 0x0F, 0x10, 0x11, 0x13, 0x15, 0x1C, 0x1F, 0x20,
            ),
            supportedPids(0x00, listOf(0xBE, 0x3F, 0xA8, 0x13)),
        )
        assertEquals(setOf(0x21, 0x40), supportedPids(0x20, listOf(0x80, 0x00, 0x00, 0x01)))
    }

    @Test
    fun `a reply with several PIDs`() {
        assertEquals(
            listOf(
                PidValue("7E8", 0x0C, 1726.0, listOf(0x1A, 0xF8)),
                PidValue("7E8", 0x0D, 60.0, listOf(0x3C)),
            ),
            decodeMode01(message(0x41, 0x0C, 0x1A, 0xF8, 0x0D, 0x3C)),
        )
    }

    @Test
    fun `a reply that cannot be read whole is null`() {
        assertNull(decodeMode01(message(0x41, 0x0C, 0x1A)), "short")
        assertNull(decodeMode01(message(0x7F, 0x01, 0x12)), "negative response")
        assertNull(decodeMode01(message(0x41, 0x0D, 0x3C, 0xA6, 0x00)), "unknown PID")
        assertNull(decodeMode01(message(0x41, 0x0D, 0x3C, 0x00)), "leftover byte")
        assertNull(decodeMode01(message(0x41)), "no PID")
        assertNull(decodeMode01(message()), "empty")
    }

    @Test
    fun `monitor status`() {
        assertEquals(MonitorStatus(milOn = true, dtcCount = 3), decodeMonitorStatus(listOf(0x83, 0x07, 0xE5, 0x00)))
        assertEquals(MonitorStatus(milOn = false, dtcCount = 0), decodeMonitorStatus(listOf(0x00, 0x07, 0xE5, 0x00)))
    }
}
