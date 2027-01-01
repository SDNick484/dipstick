package io.github.sdnick484.dipstick.core.elm

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ClassifyTest {
    private fun assertClassifies(wire: String, raw: String, expected: Reply) =
        assertEquals(expected, classify(wire, raw))

    @Test
    fun `a data line`() =
        assertClassifies("010C", "7E8 04 41 0C 1A F8 \r\r", Reply.Data(listOf("7E8 04 41 0C 1A F8")))

    @Test
    fun `searching is dropped and both modules are kept`() = assertClassifies(
        "0100",
        "SEARCHING...\r7E8 06 41 00 BE 3F A8 13 \r7E9 06 41 00 98 18 80 01 \r\r",
        Reply.Data(listOf("7E8 06 41 00 BE 3F A8 13", "7E9 06 41 00 98 18 80 01")),
    )

    @Test
    fun `echo is dropped and lower case hex is upper-cased`() =
        assertClassifies("010C", "010C\r7e8 04 41 0c 1a f8\r\r", Reply.Data(listOf("7E8 04 41 0C 1A F8")))

    @Test
    fun `NUL bytes are ignored`() = assertClassifies("010C", "\u0000\u0000NO DATA\r\r", Reply.NoData)

    @Test
    fun `unable to connect`() =
        assertClassifies("0100", "SEARCHING...\rUNABLE TO CONNECT\r\r", Reply.UnableToConnect)

    @Test
    fun `bus init error`() =
        assertClassifies("0100", "BUS INIT: ...ERROR\r\r", Reply.AdapterError("BUS INIT: ...ERROR"))

    @Test
    fun `stopped`() = assertClassifies("010C", "STOPPED\r\r", Reply.Stopped)

    @Test
    fun `question mark to an OBD request`() = assertClassifies("0600", "?\r\r", Reply.Unknown)

    @Test
    fun `question mark to an AT command`() = assertClassifies("ATPP", "?\r\r", Reply.Unknown)

    @Test
    fun `version banner is text`() =
        assertClassifies("ATI", "ELM327 v1.5\r\r", Reply.Text(listOf("ELM327 v1.5")))

    @Test
    fun `voltage is text`() = assertClassifies("ATRV", "12.4V\r\r", Reply.Text(listOf("12.4V")))

    @Test
    fun `an error line after data wins`() = assertClassifies(
        "010C",
        "7E8 04 41 0C 1A\r<DATA ERROR\r\r",
        Reply.AdapterError("<DATA ERROR"),
    )

    @Test
    fun `an unrecognised line makes the reply garbled`() = assertClassifies(
        "010C",
        "7E8 04 41 0C 1A F8\rxyz!\r\r",
        Reply.Garbled(listOf("7E8 04 41 0C 1A F8", "xyz!")),
    )

    @Test
    fun `an empty reply is garbled`() = assertClassifies("010C", "\r\r", Reply.Garbled(emptyList()))

    @Test
    fun `stray prompts and runs of spaces are tidied`() =
        assertClassifies("010C", ">7E8  04   41 0C 1A F8\r\n>\r", Reply.Data(listOf("7E8 04 41 0C 1A F8")))

    @Test
    fun `every adapter error text is recognised whatever its case`() {
        val texts = listOf("CAN ERROR", "BUS BUSY", "FB ERROR", "DATA ERROR", "BUFFER FULL", "LV RESET", "can error")
        for (text in texts) {
            assertClassifies("010C", "$text\r\r", Reply.AdapterError(text))
        }
    }

    @Test
    fun `a successful bus init banner is dropped`() = assertClassifies(
        "0100",
        "BUS INIT: ...OK\r48 6B 10 41 00 BE 3F A8 13 2A\r\r",
        Reply.Data(listOf("48 6B 10 41 00 BE 3F A8 13 2A")),
    )

    @Test
    fun `a bus init banner alone leaves nothing`() =
        assertClassifies("0100", "BUS INIT: OK\r\r", Reply.Garbled(emptyList()))

    @Test
    fun `each reply has a kind`() {
        val kinds = listOf(
            Reply.Data(emptyList()) to "data",
            Reply.Text(emptyList()) to "text",
            Reply.NoData to "no-data",
            Reply.Unknown to "unknown",
            Reply.Stopped to "stopped",
            Reply.UnableToConnect to "unable-to-connect",
            Reply.AdapterError("") to "adapter-error",
            Reply.Garbled(emptyList()) to "garbled",
            Reply.Timeout("") to "timeout",
            Reply.Disconnected to "disconnected",
        )
        for ((reply, kind) in kinds) {
            assertEquals(kind, reply.kind)
        }
    }
}
