package io.github.sdnick484.dipstick.core.testing

import io.github.sdnick484.dipstick.core.transport.Transport
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel

/** Records what is written and lets a test play the adapter's side of the link. */
class FakeTransport : Transport {
    private val channel = Channel<ByteArray>(Channel.UNLIMITED)
    private val writes = mutableListOf<String>()

    val written: List<String> get() = writes

    override val incoming: ReceiveChannel<ByteArray> get() = channel

    override suspend fun open() = Unit

    override suspend fun write(bytes: ByteArray) {
        writes += bytes.decodeToString()
    }

    /** Delivers bytes to [incoming]. */
    suspend fun push(text: String) {
        channel.send(text.encodeToByteArray())
    }

    /** Closes [incoming], as a dropped link would. */
    fun closeIncoming() {
        channel.close()
    }

    override fun close() {
        channel.close()
    }
}
