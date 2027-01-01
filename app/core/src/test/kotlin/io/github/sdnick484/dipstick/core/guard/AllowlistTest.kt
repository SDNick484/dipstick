package io.github.sdnick484.dipstick.core.guard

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
            "0900", "0902", "0A", "ATZ", "AT@1", "ATRV", "ATTP0", "ATTPA", "ATST19",
        ],
    )
    fun `permits read requests`(wire: String) = assertTrue(Allowlist.permits(wire))

    @ParameterizedTest
    @ValueSource(
        strings = [
            "", "01", "010", "010C0", "010C0D1", "010C0D04050610FF", "010c", "01 0C", "020201", "0300",
            "04", "0400", "0700", "08", "0800", "0A00", "1003", "1101", "14FFFFFF", "2701",
            "2E0102", "2F0102", "3101", "3E00", "ATSP0", "ATSH7E0", "ATPP0CSV01", "ATMA", "ATCRA7E8",
            "AT Z", "atz", "ATST00", "ATTPD", "010C\r04", "010C\n04", "ATZ\r", "010C;04", "０１００",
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
                            Regex("ATTP[0-9A-C]|ATST(?!00)[0-9A-F]{2}").matches(wire),
                        wire,
                    )
                }
            }
        }
    }
}
