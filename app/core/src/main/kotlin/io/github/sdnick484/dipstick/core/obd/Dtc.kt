package io.github.sdnick484.dipstick.core.obd

/** Replies to modes 03 (stored), 07 (pending), and 0A (permanent). */
private val DTC_REPLIES = setOf(0x43, 0x47, 0x4A)
private const val LETTERS = "PCBU"

/**
 * The codes in one trouble code reply, or null if it is not one or is cut short. CAN replies count
 * their codes; legacy ones do not, and pad with `00 00`.
 */
fun decodeDtcs(message: EcuMessage, kind: HeaderKind): List<String>? {
    if (message.bytes.firstOrNull() !in DTC_REPLIES) return null
    val body = message.bytes.drop(1)

    val pairs = when (kind) {
        HeaderKind.CAN_11, HeaderKind.CAN_29 -> {
            val count = body.firstOrNull() ?: return null
            val codes = body.drop(1)
            if (codes.size < count * 2) return null
            codes.take(count * 2).chunked(2)
        }

        HeaderKind.LEGACY -> {
            if (body.size % 2 != 0) return null
            body.chunked(2).filter { (high, low) -> high != 0 || low != 0 }
        }
    }
    return pairs.map { (high, low) -> dtcText(high, low) }
}

/** Two bits of letter, two bits of first digit, then three hex digits. */
private fun dtcText(high: Int, low: Int): String {
    val digits = (((high and 0x3F) shl 8) or low).toString(16).uppercase().padStart(4, '0')
    return "${LETTERS[high shr 6]}$digits"
}
