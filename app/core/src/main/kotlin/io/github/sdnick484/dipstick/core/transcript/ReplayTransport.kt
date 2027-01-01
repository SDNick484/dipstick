package io.github.sdnick484.dipstick.core.transcript

import io.github.sdnick484.dipstick.core.transport.Transport
import java.io.IOException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay

/** Replaces the reply to one command. [at] counts commands from zero. */
sealed interface Fault {
    val at: Int

    /** The first [keepChars] characters of the recorded reply, and no prompt. */
    data class Cut(override val at: Int, val keepChars: Int) : Fault

    /** No reply at all. */
    data class Stall(override val at: Int) : Fault

    /** [text] instead of the recorded reply, followed by the prompt. */
    data class Garbage(override val at: Int, val text: String) : Fault

    /** The link drops. */
    data class Disconnect(override val at: Int) : Fault
}

class ReplayMismatch(message: String) : AssertionError(message)

/**
 * A recorded session played back as an adapter. In [strict] mode the commands must come in the
 * recorded order. Otherwise each command gets its own recorded replies in turn, then its last one
 * again and again, and "?" if it was never recorded.
 */
class ReplayTransport(
    private val entries: List<TranscriptEntry>,
    private val faults: List<Fault> = emptyList(),
    private val strict: Boolean = true,
    private val replyDelayMs: Long = 0,
) : Transport {
    private val replies = Channel<ByteArray>(Channel.UNLIMITED)
    private var written = 0
    private var closed = false
    private val asked = mutableMapOf<String, Int>()

    override val incoming: ReceiveChannel<ByteArray> = replies

    override suspend fun open() = Unit

    override suspend fun write(bytes: ByteArray) {
        if (closed) throw IOException("link closed")
        val wire = bytes.toString(Charsets.ISO_8859_1).removeSuffix("\r")
        val index = written++
        val entry = if (strict) inOrder(index, wire) else byCommand(wire)
        delay(replyDelayMs)

        when (val fault = faults.firstOrNull { it.at == index }) {
            is Fault.Cut -> deliver(entry?.rx.orEmpty().take(fault.keepChars))
            is Fault.Stall -> Unit
            is Fault.Garbage -> deliver("${fault.text}>")
            is Fault.Disconnect -> close()
            null -> when (entry?.end) {
                null -> deliver("?\r\r>")
                "timeout" -> deliver(entry.rx)
                "closed" -> {
                    deliver(entry.rx)
                    close()
                }
                else -> deliver("${entry.rx}>")
            }
        }
    }

    override fun close() {
        closed = true
        replies.close()
    }

    private fun inOrder(index: Int, wire: String): TranscriptEntry {
        val next = entries.getOrNull(index)
        if (next?.tx != wire) {
            throw ReplayMismatch("command $index was \"$wire\", recorded: ${next?.let { "\"${it.tx}\"" } ?: "nothing"}")
        }
        return next
    }

    private fun byCommand(wire: String): TranscriptEntry? {
        val recorded = entries.filter { it.tx == wire }
        val turn = asked.getOrDefault(wire, 0)
        asked[wire] = turn + 1
        return recorded.getOrNull(turn) ?: recorded.lastOrNull()
    }

    private fun deliver(text: String) {
        replies.trySend(text.toByteArray(Charsets.ISO_8859_1))
    }
}
