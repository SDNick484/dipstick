package io.github.sdnick484.dipstick.core.elm

/** What the adapter answered to one command. */
sealed interface Reply {
    /** Hex lines from the car, upper-cased, with one space between groups. */
    data class Data(val lines: List<String>) : Reply

    /** The answer to an AT command. */
    data class Text(val lines: List<String>) : Reply

    data object NoData : Reply

    /** "?": the adapter did not understand the command. */
    data object Unknown : Reply

    data object Stopped : Reply

    data object UnableToConnect : Reply

    /** A bus or adapter fault, such as "CAN ERROR" or "BUFFER FULL". */
    data class AdapterError(val text: String) : Reply

    /** A prompt arrived, but a line is neither hex nor a known message. */
    data class Garbled(val lines: List<String>) : Reply

    /** No prompt in time. */
    data class Timeout(val partial: String) : Reply

    /** The link closed before a prompt. */
    data object Disconnected : Reply
}

/** A stable name for the type of reply, for transcripts and reports. */
val Reply.kind: String
    get() = when (this) {
        is Reply.Data -> "data"
        is Reply.Text -> "text"
        Reply.NoData -> "no-data"
        Reply.Unknown -> "unknown"
        Reply.Stopped -> "stopped"
        Reply.UnableToConnect -> "unable-to-connect"
        is Reply.AdapterError -> "adapter-error"
        is Reply.Garbled -> "garbled"
        is Reply.Timeout -> "timeout"
        Reply.Disconnected -> "disconnected"
    }

private val lineBreak = Regex("[\r\n]")
private val hexLine = Regex("[0-9A-Fa-f ]+")
private val spaceRun = Regex(" +")

// "ERROR" covers "CAN ERROR", "FB ERROR", "DATA ERROR", and "BUS INIT: ...ERROR".
private val errorTexts = listOf("ERROR", "BUS BUSY", "BUFFER FULL", "LV RESET")

/** Classifies [raw], everything received before the prompt, as the reply to [wire]. */
fun classify(wire: String, raw: String): Reply {
    var lines = raw.filterNot { it == '\u0000' || it == '>' }
        .split(lineBreak)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
    if (lines.firstOrNull() == wire) lines = lines.drop(1)
    lines = lines.filterNot(::isProgress)

    if (lines.isEmpty()) return Reply.Garbled(emptyList())
    if (wire.startsWith("AT")) return if ("?" in lines) Reply.Unknown else Reply.Text(lines)

    lines.firstNotNullOfOrNull(::knownMessage)?.let { return it }
    return if (lines.all(hexLine::matches)) {
        Reply.Data(lines.map { it.uppercase().replace(spaceRun, " ") })
    } else {
        Reply.Garbled(lines)
    }
}

/** Lines the adapter prints while it connects, ahead of the reply itself. */
private fun isProgress(line: String): Boolean =
    line.startsWith("SEARCHING", ignoreCase = true) ||
        line.startsWith("BUS INIT", ignoreCase = true) && line.endsWith("OK", ignoreCase = true)

private fun knownMessage(line: String): Reply? = when {
    line == "?" -> Reply.Unknown
    line.equals("NO DATA", ignoreCase = true) -> Reply.NoData
    line.equals("STOPPED", ignoreCase = true) -> Reply.Stopped
    line.equals("UNABLE TO CONNECT", ignoreCase = true) -> Reply.UnableToConnect
    errorTexts.any { line.contains(it, ignoreCase = true) } -> Reply.AdapterError(line)
    else -> null
}
