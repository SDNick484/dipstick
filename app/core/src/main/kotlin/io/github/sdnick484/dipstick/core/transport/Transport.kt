package io.github.sdnick484.dipstick.core.transport

import kotlinx.coroutines.channels.ReceiveChannel

/**
 * A byte link to an adapter. Implementations only move bytes: what may be sent is
 * decided by `GuardedTransport`, which is the only caller of [write].
 */
interface Transport {
    /** Throws `IOException` when the link cannot be opened. */
    suspend fun open()

    /** Throws `IOException` when the link is down. */
    suspend fun write(bytes: ByteArray)

    /** Closed when the link drops or [close] is called. */
    val incoming: ReceiveChannel<ByteArray>

    fun close()
}
