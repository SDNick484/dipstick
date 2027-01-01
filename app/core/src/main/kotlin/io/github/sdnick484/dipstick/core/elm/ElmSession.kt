package io.github.sdnick484.dipstick.core.elm

import io.github.sdnick484.dipstick.core.guard.Command
import io.github.sdnick484.dipstick.core.guard.GuardedTransport
import java.io.IOException
import kotlinx.coroutines.withTimeoutOrNull

/** One command and what came back. [raw] is the text before the prompt, or all there was of it. */
data class Exchange(val wire: String, val raw: String, val reply: Reply, val sentAtMs: Long, val elapsedMs: Long)

/**
 * Sends one command at a time and waits for its reply. Not safe for concurrent
 * calls: an adapter handles one command at a time.
 */
class ElmSession(
    private val link: GuardedTransport,
    private val clock: () -> Long, // monotonic milliseconds
    private val onExchange: (Exchange) -> Unit = {},
) {
    suspend fun open() = link.open()

    /**
     * Reads and discards until nothing has arrived for [quietMs], or [maxMs] has passed, so that what
     * an adapter was still saying is not read as the next reply. None of it reaches [onExchange].
     */
    suspend fun settle(quietMs: Long = 300, maxMs: Long = 2_000) {
        withTimeoutOrNull(maxMs) {
            var arrived = true
            while (arrived) {
                arrived = withTimeoutOrNull(quietMs) { link.incoming.receiveCatching().isSuccess } ?: false
            }
        }
    }

    suspend fun exchange(command: Command, timeoutMs: Long = 5_000): Exchange {
        discardLateBytes()
        val received = StringBuilder()
        val sentAt = clock()
        // null is a timeout; false is a link that closed or could not be written.
        val prompted = try {
            link.send(command)
            withTimeoutOrNull(timeoutMs) { readToPrompt(received) }
        } catch (_: IOException) {
            false
        }
        val elapsed = clock() - sentAt

        val raw = received.toString()
        val reply = when (prompted) {
            true -> classify(command.wire, raw)
            false -> Reply.Disconnected
            null -> Reply.Timeout(raw)
        }
        return Exchange(command.wire, raw, reply, sentAt, elapsed).also(onExchange)
    }

    fun close() = link.close()

    /** Drops what arrived after an earlier command gave up, so it is not read as the next reply. */
    private fun discardLateBytes() {
        while (link.incoming.tryReceive().isSuccess) {
            // Keep draining.
        }
    }

    /**
     * Appends to [into] up to the prompt. False if the link closed first. An adapter
     * never answers with nothing, so a prompt before any text is a stray one.
     */
    private suspend fun readToPrompt(into: StringBuilder): Boolean {
        while (true) {
            val chunk = link.incoming.receiveCatching().getOrNull() ?: return false
            // One byte is one character, so a stray high byte cannot swallow its neighbours.
            val text = chunk.toString(Charsets.ISO_8859_1)
            for (char in text) {
                if (char != '>') {
                    into.append(char)
                } else if (into.any { !it.isWhitespace() && it != '\u0000' }) {
                    return true
                }
            }
        }
    }
}
