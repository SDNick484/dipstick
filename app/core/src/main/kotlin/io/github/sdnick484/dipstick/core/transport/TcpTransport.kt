package io.github.sdnick484.dipstick.core.transport

import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val CONNECT_TIMEOUT_MS = 5_000
private const val READ_BUFFER_BYTES = 1024

/** A TCP link, which is how ELM327-emulator is reached. */
class TcpTransport(private val host: String, private val port: Int) : Transport {
    private val socket = Socket()
    private val received = Channel<ByteArray>(Channel.UNLIMITED)

    override val incoming: ReceiveChannel<ByteArray> get() = received

    override suspend fun open() {
        val input = withContext(Dispatchers.IO) {
            socket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            socket.getInputStream()
        }
        // It ends with the socket, so nothing has to cancel it.
        CoroutineScope(Dispatchers.IO).launch { read(input) }
    }

    override suspend fun write(bytes: ByteArray) = withContext(Dispatchers.IO) {
        socket.getOutputStream().write(bytes)
    }

    override fun close() {
        socket.close()
        // There is no reader to do this if the link never opened.
        received.close()
    }

    private fun read(input: InputStream) {
        val buffer = ByteArray(READ_BUFFER_BYTES)
        try {
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                received.trySend(buffer.copyOf(count))
            }
        } catch (_: IOException) {
            // A dropped link and a closed socket both end the stream.
        } finally {
            received.close()
        }
    }
}
