package io.github.sdnick484.dipstick.core.transcript

import io.github.sdnick484.dipstick.core.elm.Reply
import io.github.sdnick484.dipstick.core.elm.classify
import io.github.sdnick484.dipstick.core.obd.EcuMessage
import io.github.sdnick484.dipstick.core.obd.HeaderKind
import io.github.sdnick484.dipstick.core.obd.Parsed
import io.github.sdnick484.dipstick.core.obd.decodeVin
import io.github.sdnick484.dipstick.core.obd.parseData
import kotlinx.serialization.json.JsonObject

/** A transcript still holds something that looks like a VIN. It carries no text, so no log can. */
class VinLeakException : IllegalStateException()

private const val VIN_CHAR = "[A-HJ-NPR-Z0-9]"

/** Seventeen VIN characters standing alone, as in text. */
private val vinToken = Regex("(?<![A-Za-z0-9])$VIN_CHAR{17}(?![A-Za-z0-9])")

/** Seventeen or more in a row, as in the bytes of a message. */
private val vinRun = Regex("$VIN_CHAR{17,}")

private val hexOnly = Regex("[0-9A-F]+")
private val hexLine = Regex("[0-9A-Fa-f ]+")
private val rawLine = Regex("[^\r\n]+")

/** A CAN continuation frame carries seven bytes of the message, and 0x55 is a common padding byte. */
private const val FRAGMENT_BYTES = 7
private const val PADDING = 0x55
private const val MAX_PADDING = 3
private val vinChar = Regex(VIN_CHAR)

/** The progress lines that carry nothing else. */
private val progressLine = Regex("SEARCHING\\.*|BUS INIT[:. ]*OK", RegexOption.IGNORE_CASE)

object Redactor {
    /**
     * Removes the VIN. It can only be on the wire once mode 09 has been asked for something other
     * than its `0900` bitmap, and a late, split, or misread reply can put it anywhere after that. So
     * the first such reply is rewritten or dropped, and every reply after it becomes [REDACTED],
     * whatever was asked. A session that wants the rest of its replies asks for the VIN last.
     *
     * A `0900` bitmap is kept and a `0902` VIN becomes [FAKE_VIN], but only when every byte of the
     * reply is understood under [kind]. Anything else from mode 09 becomes [REDACTED].
     */
    fun redact(entries: List<TranscriptEntry>, kind: HeaderKind?): List<TranscriptEntry> {
        val request = entries.indexOfFirst { it.tx.startsWith("09") && it.tx != "0900" }
        return entries.mapIndexed { index, entry ->
            val safe = when {
                request >= 0 && index > request -> null
                !entry.tx.startsWith("09") -> entry.rx
                kind == null -> null
                entry.tx == "0900" -> entry.rx.takeIf { isSupportBitmap(entry, kind) }
                entry.tx == "0902" -> replaceVins(entry, kind)
                else -> null
            }
            entry.copy(rx = safe ?: REDACTED)
        }
    }

    /** Every VIN-like string in the replies, whatever was asked and whatever the protocol. */
    fun findVins(entries: List<TranscriptEntry>): Set<String> {
        val found = mutableSetOf<String>()
        for (entry in entries) {
            // Clones send stray NUL bytes, which would split a VIN written as text.
            for (text in listOf(entry.rx, entry.rx.replace("\u0000", ""))) {
                vinToken.findAll(text).map { it.value }.filterNot(hexOnly::matches).forEach(found::add)
            }

            val lines = when (val reply = classify(entry.tx, entry.rx)) {
                is Reply.Data -> reply.lines
                is Reply.Garbled -> reply.lines.filter(hexLine::matches)
                else -> continue
            }
            for (kind in HeaderKind.entries) {
                val messages = (parseData(lines, kind) as? Parsed.Messages)?.messages ?: continue
                for (message in messages) {
                    val ascii = message.bytes.map { it.toChar() }.joinToString("")
                    vinRun.findAll(ascii).forEach { found += it.value.take(17) }
                }
                // Legacy protocols split the VIN over five messages, so no single one holds a run.
                messages.groupBy { it.ecu }.values.forEach { decodeVin(it)?.let(found::add) }
            }
        }
        return found
    }

    /**
     * The indexes of the entries with a line that could be part of a VIN: a frame ending in seven
     * VIN characters, even one with no first frame to reassemble it from. Only the reply that holds
     * the whole of [FAKE_VIN] is exempt.
     */
    fun findVinFragments(entries: List<TranscriptEntry>): List<Int> = entries.indices.filter { index ->
        val entry = entries[index]
        entry.rx != REDACTED && entry.rx.split('\r', '\n').any(::isFragment) && !holdsOnlyFakeVin(entry)
    }

    /** Redacts and encodes, and throws [VinLeakException] rather than let a VIN out. */
    fun export(transcript: Transcript, kind: HeaderKind?): String {
        val entries = redact(transcript.entries, kind)
        if (findVins(entries).any { it != FAKE_VIN }) throw VinLeakException()
        if (findVinFragments(entries).isNotEmpty()) throw VinLeakException()
        if (transcript.report?.let(::reportHoldsVin) == true) throw VinLeakException()
        return TranscriptCodec.encode(transcript.copy(entries = entries))
    }
}

private val vinWindow = Regex("(?=$VIN_CHAR{17})")

/**
 * Whether the encoded report has seventeen VIN characters in a row, whatever surrounds them, other
 * than [FAKE_VIN] itself. Encoding escapes none of those characters, so a string cannot hide one.
 */
internal fun reportHoldsVin(report: JsonObject): Boolean {
    val text = report.toString()
    return vinWindow.findAll(text).any { !text.startsWith(FAKE_VIN, it.range.first) }
}

private fun isFragment(line: String): Boolean {
    val text = line.filterNot { it == '\u0000' || it == '>' }
    if (!hexLine.matches(text)) return false
    val digits = text.filterNot { it == ' ' }
    if (digits.length < 2 * FRAGMENT_BYTES) return false
    val last = digits.takeLast(2 * FRAGMENT_BYTES).chunked(2).map { it.toInt(16) }
    return last.all { vinChar.matches(it.toChar().toString()) } && last.count { it == PADDING } <= MAX_PADDING
}

/** A `0902` reply that rebuilding would not change: every byte is understood and the VIN is the fake. */
private fun holdsOnlyFakeVin(entry: TranscriptEntry): Boolean =
    entry.tx == "0902" && HeaderKind.entries.any { replaceVins(entry, it) == entry.rx }

/** A byte of a reply, and where its two hex digits sit in the raw text. */
private class RawByte(val high: Int, val low: Int, rx: CharSequence) {
    val value = "${rx[high]}${rx[low]}".toInt(16)
}

private class RawMessage(val ecu: String, val total: Int) {
    val bytes = mutableListOf<RawByte>()

    /** Bytes of this message's frames that are not part of it: CAN padding or a legacy checksum. */
    val unused = mutableListOf<RawByte>()

    fun add(data: List<RawByte>) {
        val used = data.take(total - bytes.size)
        bytes += used
        unused += data.drop(used.size)
    }

    fun toMessage() = EcuMessage(ecu, bytes.map { it.value })
}

private fun isSupportBitmap(entry: TranscriptEntry, kind: HeaderKind): Boolean {
    val messages = locate(entry, kind) ?: return false
    return messages.isNotEmpty() && messages.all { it.toMessage().bytes.take(2) == listOf(0x49, 0x00) }
}

/**
 * The reply with each ECU's VIN digits overwritten by [FAKE_VIN], or null if that cannot be done.
 * Bytes outside the messages become 00: padding can be left over from the VIN, and a legacy checksum
 * was computed over it.
 */
private fun replaceVins(entry: TranscriptEntry, kind: HeaderKind): String? {
    val messages = locate(entry, kind) ?: return null
    val out = StringBuilder(entry.rx)
    var replaced = false
    for (all in messages.groupBy { it.ecu }.values) {
        // A negative response, such as "response pending", carries no VIN.
        val group = all.filterNot { it.toMessage().bytes.take(2) == listOf(0x7F, 0x09) }
        if (group.isEmpty()) continue
        // Each needs its type and the number or count that follows it.
        if (group.any { it.bytes.size < 3 || it.toMessage().bytes.take(2) != listOf(0x49, 0x02) }) return null
        if (decodeVin(group.map { it.toMessage() }) == null) return null

        // The same bytes decodeVin read: after the three that number each message, and any padding.
        val vin = group.sortedBy { it.bytes[2].value }
            .flatMap { it.bytes.drop(3) }
            .dropWhile { it.value == 0 }
        vin.zip(FAKE_VIN.toList()).forEach { (byte, char) ->
            val digits = char.code.toString(16).uppercase()
            out.setCharAt(byte.high, digits[0])
            out.setCharAt(byte.low, digits[1])
        }
        replaced = true
    }
    for (byte in messages.flatMap { it.unused }) {
        out.setCharAt(byte.high, '0')
        out.setCharAt(byte.low, '0')
    }
    return out.toString().takeIf { replaced }
}

/**
 * The messages of one reply with the position of each byte. Null unless every line is the echo, a
 * bare progress line, or a frame that `parseData` reads and uses.
 */
private fun locate(entry: TranscriptEntry, kind: HeaderKind): List<RawMessage>? {
    val rx = entry.rx
    val lines = rawLine.findAll(rx)
        .map { it.range to it.value.filterNot { char -> char == '\u0000' || char == '>' }.trim() }
        .filter { (_, text) -> text.isNotEmpty() }
        .toList()
        .let { all -> if (all.firstOrNull()?.second == entry.tx) all.drop(1) else all }
        .filterNot { (_, text) -> progressLine.matches(text) }
    if (lines.any { (_, text) -> !hexLine.matches(text) }) return null

    val parsed = parseData(lines.map { it.second }, kind) as? Parsed.Messages ?: return null

    // parseData accepted the lines, so the frame structure below can be relied on.
    val messages = mutableListOf<RawMessage>()
    val open = mutableMapOf<String, RawMessage>()
    for ((range, _) in lines) {
        val digits = range.filter { rx[it].digitToIntOrNull(16) != null }
        fun bytes(from: Int) = digits.drop(from).chunked(2).map { RawByte(it[0], it[1], rx) }
        fun text(from: Int, to: Int) = digits.subList(from, to).map { rx[it] }.joinToString("").uppercase()

        if (kind == HeaderKind.LEGACY) {
            val data = bytes(6)
            messages += RawMessage(text(4, 6), data.size - 1).apply { add(data) } // the last is the checksum
            continue
        }
        val headerDigits = if (kind == HeaderKind.CAN_11) 3 else 8
        val ecu = text(0, headerDigits)
        val frame = bytes(headerDigits)
        val low = frame[0].value and 0x0F
        when (frame[0].value shr 4) {
            0 -> messages += RawMessage(ecu, low).apply { add(frame.drop(1)) }
            1 -> {
                val message = RawMessage(ecu, (low shl 8) or frame[1].value).apply { add(frame.drop(2)) }
                messages += message
                open[ecu] = message
            }
            2 -> open.getValue(ecu).add(frame.drop(1))
            else -> return null // Flow control is ignored by the parser, so its bytes are not understood.
        }
    }
    // If the two readings ever differ, nothing here can be trusted.
    return messages.takeIf { found -> found.map { it.toMessage() } == parsed.messages }
}
