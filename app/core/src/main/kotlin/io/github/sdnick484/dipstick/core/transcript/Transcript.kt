package io.github.sdnick484.dipstick.core.transcript

import io.github.sdnick484.dipstick.core.elm.Exchange
import io.github.sdnick484.dipstick.core.elm.Reply
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

/** Stands in for the vehicle's VIN in everything exported. */
const val FAKE_VIN = "TESTV1N0000000000"

/** Replaces a whole reply that may identify the vehicle and cannot be rewritten. */
const val REDACTED = "[redacted]"

private const val KIND = "dipstick-probe"
private const val VERSION = 1

/**
 * [slot] is "A", "B", or "C": which car, without naming it. [app] is the build that recorded it, as
 * "dipstick-probe <version>+<commit>".
 */
@Serializable
data class TranscriptHeader(
    val v: Int = VERSION,
    val kind: String = KIND,
    val slot: String,
    val scenario: String,
    val app: String,
)

/**
 * One command and its reply. [t] is milliseconds from the first command, and [end] is how the reply
 * ended, [ms] milliseconds after the command was sent: "prompt", "timeout", or "closed". [rx] never
 * holds the prompt itself.
 */
@Serializable
data class TranscriptEntry(val t: Long, val tx: String, val rx: String, val end: String, val ms: Long)

data class Transcript(
    val header: TranscriptHeader,
    val entries: List<TranscriptEntry>,
    val report: JsonObject? = null,
)

/** JSON Lines: the header, one line per entry, then `{"report":...}` if there is one. */
object TranscriptCodec {
    // The header's version and kind have defaults and must still be written.
    private val json = Json { encodeDefaults = true }

    fun encode(t: Transcript): String = buildString {
        appendLine(json.encodeToString(t.header))
        t.entries.forEach { appendLine(json.encodeToString(it)) }
        t.report?.let { appendLine(JsonObject(mapOf("report" to it)).toString()) }
    }

    /** Throws `IllegalArgumentException` if [text] is not a transcript this version reads. */
    fun decode(text: String): Transcript {
        val lines = text.lines().filter { it.isNotBlank() }.map { json.parseToJsonElement(it).jsonObject }
        require(lines.isNotEmpty()) { "empty transcript" }
        val first = lines.first()
        // Checked on the object, because decoding would fill a missing one with its default.
        require(first["kind"] == JsonPrimitive(KIND) && first["v"] == JsonPrimitive(VERSION)) {
            "not a version $VERSION $KIND transcript"
        }
        val header = json.decodeFromJsonElement<TranscriptHeader>(first)
        val last = lines.last().takeIf { it.keys == setOf("report") }
        val entries = lines.subList(1, if (last == null) lines.size else lines.size - 1)
            .map { json.decodeFromJsonElement<TranscriptEntry>(it) }
        return Transcript(header, entries, last?.getValue("report")?.jsonObject)
    }
}

/** Collects a session's exchanges. Pass [record] as the session's `onExchange`. */
class TranscriptRecorder {
    private val recorded = mutableListOf<TranscriptEntry>()
    private var startMs = 0L

    val entries: List<TranscriptEntry> get() = recorded.toList()

    fun record(exchange: Exchange) {
        if (recorded.isEmpty()) startMs = exchange.sentAtMs
        val end = when (exchange.reply) {
            is Reply.Timeout -> "timeout"
            Reply.Disconnected -> "closed"
            else -> "prompt"
        }
        recorded += TranscriptEntry(exchange.sentAtMs - startMs, exchange.wire, exchange.raw, end, exchange.elapsedMs)
    }
}
