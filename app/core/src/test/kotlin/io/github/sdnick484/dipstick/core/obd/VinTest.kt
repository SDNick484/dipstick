package io.github.sdnick484.dipstick.core.obd

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class VinTest {

    /** Stands in for a real VIN. */
    private val vin = "REALV1N1234567890"

    private fun can(text: String, ecu: String = "7E8") =
        EcuMessage(ecu, listOf(0x49, 0x02, 0x01) + text.map { it.code })

    /** Five messages of four bytes each, the VIN padded in front with 00. */
    private fun legacy(text: String, ecu: String = "10"): List<EcuMessage> =
        (List(20 - text.length) { 0 } + text.map { it.code })
            .chunked(4)
            .mapIndexed { index, data -> EcuMessage(ecu, listOf(0x49, 0x02, index + 1) + data) }

    @Test
    fun `from one CAN message`() {
        assertEquals(vin, decodeVin(listOf(can(vin))))
    }

    @Test
    fun `from five legacy messages, in any order`() {
        assertEquals(vin, decodeVin(legacy(vin)))
        assertEquals(vin, decodeVin(legacy(vin).reversed()))
    }

    @Test
    fun `the first ECU with a VIN wins`() {
        val other = "9THERV1N123456789"
        assertEquals(vin, decodeVin(listOf(EcuMessage("7E9", listOf(0x7F, 0x09, 0x12)), can(vin), can(other, "7EA"))))
        assertEquals(vin, decodeVin(legacy(vin).zip(legacy(other, "18")).flatMap { it.toList() }))
    }

    @Test
    fun `absent or short is null`() {
        assertNull(decodeVin(emptyList()))
        assertNull(decodeVin(listOf(EcuMessage("7E8", listOf(0x41, 0x0C, 0x1A, 0xF8)))))
        assertNull(decodeVin(listOf(EcuMessage("7E8", listOf(0x49, 0x02, 0x01, 0x52, 0x45)))))
        assertNull(decodeVin(listOf(can(vin + "1"))))
    }

    @Test
    fun `a missing or repeated legacy message is null`() {
        val messages = legacy(vin)
        assertNull(decodeVin(messages - messages[2]))
        assertNull(decodeVin(listOf(messages[0], messages[1], messages[1], messages[3], messages[4])))
    }

    @Test
    fun `characters outside the VIN alphabet are null`() {
        for (bad in listOf('I', 'O', 'Q', 'a', ' ', '-')) {
            assertNull(decodeVin(listOf(can(bad + vin.drop(1)))), "'$bad'")
        }
    }
}
