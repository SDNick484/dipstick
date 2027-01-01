package io.github.sdnick484.dipstick.core.obd

/** One ECU's message. [ecu] is "7E8", "18DAF110", or the legacy source byte such as "10". */
data class EcuMessage(val ecu: String, val bytes: List<Int>)

sealed interface Parsed {
    data class Messages(val messages: List<EcuMessage>) : Parsed
    data class Malformed(val reason: String, val line: String) : Parsed
}

/**
 * Turns the data lines of one reply into messages, in the order each message's first line arrived.
 * One bad line makes the whole reply [Parsed.Malformed].
 */
fun parseData(lines: List<String>, kind: HeaderKind): Parsed = when (kind) {
    HeaderKind.CAN_11 -> parseCan(lines, headerDigits = 3)
    HeaderKind.CAN_29 -> parseCan(lines, headerDigits = 8)
    HeaderKind.LEGACY -> parseLegacy(lines)
}

private const val HEX_DIGITS = "0123456789ABCDEF"
private const val LEGACY_HEADER_BYTES = 3
/** A classic CAN frame, PCI byte included. */
private const val FRAME_MAX = 8
private const val SINGLE_FRAME_MAX = 7
private const val FIRST_FRAME_DATA = 6
private const val CONSECUTIVE_FRAME_DATA = 7

/** The line without spaces and in upper case, or null if anything else in it is not hex. */
private fun hexDigits(line: String): String? =
    line.replace(" ", "").uppercase().takeIf { digits -> digits.all { it in HEX_DIGITS } }

/** An even number of hex digits as byte values. */
private fun toBytes(digits: String): List<Int> = digits.chunked(2).map { it.toInt(16) }

private fun parseLegacy(lines: List<String>): Parsed {
    val messages = lines.map { line ->
        val digits = hexDigits(line) ?: return Parsed.Malformed("not hex", line)
        if (digits.length % 2 != 0) return Parsed.Malformed("half a byte", line)
        val bytes = toBytes(digits)
        // Header, at least one data byte, and the checksum, which is not verified.
        if (bytes.size < LEGACY_HEADER_BYTES + 2) return Parsed.Malformed("line too short", line)
        val source = digits.substring(4, 6)
        EcuMessage(source, bytes.subList(LEGACY_HEADER_BYTES, bytes.size - 1))
    }
    return Parsed.Messages(messages)
}

/** A message being collected. [total] is the length its single or first frame stated. */
private class Pending(val ecu: String, val total: Int, val firstLine: String) {
    val bytes = mutableListOf<Int>()
    private var nextSequence = 1

    val remaining get() = total - bytes.size

    /** Takes a frame's data, dropping any padding past the stated length. */
    fun add(data: List<Int>) {
        bytes += data.take(remaining)
    }

    fun takeSequence(sequence: Int): Boolean {
        if (sequence != nextSequence) return false
        nextSequence = (nextSequence + 1) % 16
        return true
    }
}

private fun parseCan(lines: List<String>, headerDigits: Int): Parsed {
    val messages = mutableListOf<Pending>()
    val incomplete = mutableMapOf<String, Pending>()

    for (line in lines) {
        fun malformed(reason: String) = Parsed.Malformed(reason, line)

        val digits = hexDigits(line) ?: return malformed("not hex")
        if (digits.length < headerDigits + 2) return malformed("line too short")
        if ((digits.length - headerDigits) % 2 != 0) return malformed("half a byte")

        val ecu = digits.take(headerDigits)
        val frame = toBytes(digits.drop(headerDigits))
        // Longer than this is lines run together, and reading it as padding would lose data.
        if (frame.size > FRAME_MAX) return malformed("frame too long")
        val low = frame[0] and 0x0F

        when (frame[0] shr 4) {
            0 -> {
                incomplete[ecu]?.let { return Parsed.Malformed("message incomplete", it.firstLine) }
                if (low !in 1..SINGLE_FRAME_MAX) return malformed("bad single frame length")
                if (frame.size - 1 < low) return malformed("single frame cut short")
                messages += Pending(ecu, low, line).apply { add(frame.drop(1)) }
            }

            1 -> {
                incomplete[ecu]?.let { return Parsed.Malformed("message incomplete", it.firstLine) }
                // A first frame is always full, so anything less was cut.
                if (frame.size < 2 + FIRST_FRAME_DATA) return malformed("first frame cut short")
                val total = (low shl 8) or frame[1]
                if (total <= SINGLE_FRAME_MAX) return malformed("bad first frame length")
                val pending = Pending(ecu, total, line).apply { add(frame.drop(2)) }
                messages += pending
                incomplete[ecu] = pending
            }

            2 -> {
                val pending = incomplete[ecu] ?: return malformed("continuation with no start")
                if (!pending.takeSequence(low)) return malformed("continuation out of sequence")
                // Only the last frame may be shorter than full, and only by its padding.
                if (frame.size - 1 < minOf(pending.remaining, CONSECUTIVE_FRAME_DATA)) {
                    return malformed("continuation cut short")
                }
                pending.add(frame.drop(1))
                if (pending.remaining == 0) incomplete.remove(ecu)
            }

            3 -> Unit // Flow control carries no data.

            else -> return malformed("unknown frame type")
        }
    }

    messages.firstOrNull { it.remaining > 0 }?.let {
        return Parsed.Malformed("message incomplete", it.firstLine)
    }
    return Parsed.Messages(messages.map { EcuMessage(it.ecu, it.bytes.toList()) })
}
