package io.github.sdnick484.dipstick.core.obd

/** The reply to mode 09 PID 02. */
private val VIN_REPLY = listOf(0x49, 0x02)
private const val VIN_LENGTH = 17
private val VIN_ALPHABET = (('0'..'9') + ('A'..'Z')).toSet() - setOf('I', 'O', 'Q')

/**
 * The VIN in the messages of one `0902` reply, taken from the first ECU that sends one. CAN sends one
 * message; legacy protocols send five, numbered, with the first padded by `00`.
 */
fun decodeVin(messages: List<EcuMessage>): String? {
    // Byte 2 is the item count on CAN (01) and the message number on legacy.
    val replies = messages.filter { it.bytes.size > VIN_REPLY.size && it.bytes.take(VIN_REPLY.size) == VIN_REPLY }
    val ecu = replies.firstOrNull()?.ecu ?: return null
    val parts = replies.filter { it.ecu == ecu }.sortedBy { it.bytes[2] }
    // A lost or repeated message would otherwise give a plausible but wrong VIN.
    if (parts.map { it.bytes[2] } != (1..parts.size).toList()) return null

    val vin = parts.flatMap { it.bytes.drop(3) }
        .dropWhile { it == 0 }
        .map { it.toChar() }
        .joinToString("")
    return vin.takeIf { it.length == VIN_LENGTH && it.all { char -> char in VIN_ALPHABET } }
}
