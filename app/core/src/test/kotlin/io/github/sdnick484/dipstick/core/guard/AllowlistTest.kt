package io.github.sdnick484.dipstick.core.guard

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.random.Random

class AllowlistTest {
    @ParameterizedTest
    @ValueSource(
        strings = [
            "0100", "010C", "010C1", "010C0D", "010C0D04050610", "020200", "03", "0600", "07",
            "0900", "0902", "0A", "ATZ", "AT@1", "ATRV", "ATTP0", "ATTP9",
        ],
    )
    fun `permits read requests`(wire: String) = assertTrue(Allowlist.permits(wire))

    @ParameterizedTest
    @ValueSource(
        strings = [
            "", "01", "010", "010C0", "010C0D1", "010C0D04050610FF", "010c", "01 0C", "020201", "0300",
            "04", "0400", "0700", "08", "0800", "0A00", "1003", "1101", "14FFFFFF", "2701",
            "2E0102", "2F0102", "3101", "3E00", "ATSP0", "ATSH7E0", "ATPP0CSV01", "ATMA", "ATCRA7E8",
            "AT Z", "atz", "ATD", "ATAT0", "ATIGN", "ATPC", "ATST00", "ATST19", "ATTPA", "ATTPC",
            "010C\r04", "010C\n04", "ATZ\r", "010C;04", "０１００",
        ],
    )
    fun `refuses everything else`(wire: String) = assertFalse(Allowlist.permits(wire))

    @Test
    fun `anything permitted is in the documented grammar`() {
        val alphabet = "0123456789ABCDEFabcdefAT@ \r\nZSPHRVMI"
        val documented =
            Regex("01[0-9A-F]{2}[1-9]?|01([0-9A-F]{2}){2,6}|02[0-9A-F]{2}00|0[69][0-9A-F]{2}|03|07|0A|AT.*")
        val random = Random(20261231)
        repeat(200_000) {
            val wire = String(CharArray(random.nextInt(0, 17)) { alphabet[random.nextInt(alphabet.length)] })
            if (Allowlist.permits(wire)) {
                assertTrue(documented.matches(wire), wire)
                if (wire.startsWith("AT")) {
                    assertTrue(
                        At.entries.any { it.wire == wire } ||
                            Regex("ATTP[0-9]").matches(wire),
                        wire,
                    )
                }
            }
        }
    }

    private val hexDigits = "0123456789ABCDEF".map { it.toString() }

    private fun longer(strings: List<String>, by: List<String>) = strings.flatMap { start -> by.map { start + it } }

    @Test
    fun `of every mode with up to three more digits only the read requests are permitted`() {
        val bytes = longer(hexDigits, hexDigits)
        val expected = setOf("03", "07", "0A") +
            bytes.map { "01$it" } + // one PID
            longer(bytes.map { "01$it" }, listOf("1", "2", "3", "4", "5", "6", "7", "8", "9")) + // and a reply count
            bytes.map { "06$it" } +
            bytes.map { "09$it" }

        val lengths = generateSequence(bytes) { longer(it, hexDigits) }.take(4)
        assertEquals(expected, lengths.flatten().filter(Allowlist::permits).toSet())
    }

    @Test
    fun `of every mode 02 request with four digits only frame 00 is permitted`() {
        val bytes = longer(hexDigits, hexDigits)
        assertEquals(
            bytes.map { "02${it}00" },
            longer(bytes.map { "02$it" }, bytes).filter(Allowlist::permits),
        )
    }

    @Test
    fun `of every short AT command only the ones the probe needs are permitted`() {
        val expected = setOf(
            "ATZ", "ATI", "AT@1", "ATE0", "ATL0", "ATS0", "ATS1", "ATH1", "ATM0", "ATAT1", "ATAT2",
            "ATDP", "ATDPN", "ATRV",
            "ATTP0", "ATTP1", "ATTP2", "ATTP3", "ATTP4", "ATTP5", "ATTP6", "ATTP7", "ATTP8", "ATTP9",
        )
        val alphabet = (('0'..'9') + ('A'..'Z') + '@').map { it.toString() }

        val lengths = generateSequence(alphabet) { longer(it, alphabet) }.take(3)
        assertEquals(expected, lengths.flatten().map { "AT$it" }.filter(Allowlist::permits).toSet())
        // The types can build these and no others.
        assertEquals(expected, (At.entries + ('0'..'9').map(::AtTryProtocol)).map { it.wire }.toSet())
    }
}
