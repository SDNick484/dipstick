package io.github.sdnick484.dipstick.core.guard

import io.github.sdnick484.dipstick.core.transport.Transport
import kotlinx.coroutines.channels.ReceiveChannel

/** A command that is not a read request. */
class RefusedCommandException(val wire: String) : IllegalArgumentException()

/** The only writer to a [Transport]: nothing [Allowlist] refuses gets through. */
class GuardedTransport(private val inner: Transport) {
    suspend fun open() = inner.open()

    suspend fun send(command: Command) = sendWire(command.wire)

    internal suspend fun sendWire(wire: String) {
        if (!Allowlist.permits(wire)) throw RefusedCommandException(wire)
        inner.write("$wire\r".encodeToByteArray())
    }

    val incoming: ReceiveChannel<ByteArray> get() = inner.incoming

    fun close() = inner.close()
}
