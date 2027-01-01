package io.github.sdnick484.dipstick.android

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import io.github.sdnick484.dipstick.core.transport.Transport
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private val SERIAL_PORT = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

private const val CONNECT_LIMIT_MS = 10_000L
private const val WRITE_LIMIT_MS = 5_000L
private const val READ_BUFFER_BYTES = 1024

/** The part of a `BluetoothSocket` used here. Any call may throw, and not only `IOException`. */
internal interface SppSocket {
    val input: InputStream
    val output: OutputStream

    /** Blocks until connected. [close] ends the wait. */
    fun connect()

    fun close()
}

/**
 * A Bluetooth Classic serial link. The blocking socket calls have no time limit of their own, and
 * closing the socket is the only way to end one, so that is what happens when a limit here passes.
 */
class BluetoothSppTransport internal constructor(
    /** What to try, in order. Each is used only if the one before it was refused. */
    private val sockets: List<() -> SppSocket>,
    /** For all the attempts together. */
    private val connectLimitMs: Long = CONNECT_LIMIT_MS,
    private val writeLimitMs: Long = WRITE_LIMIT_MS,
) : Transport {
    /** Some adapters refuse a secure socket, so an insecure one is the second try. */
    constructor(device: BluetoothDevice) : this(listOf({ rfcomm(device, true) }, { rfcomm(device, false) }))

    /** Not tied to a caller, so that a call that will not return holds up no one. */
    private val blocking = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val received = Channel<ByteArray>(Channel.UNLIMITED)

    private val lock = Any()
    private var closed = false
    private var socket: SppSocket? = null

    override val incoming: ReceiveChannel<ByteArray> get() = received

    override suspend fun open() = within(connectLimitMs) {
        var refusal: IOException? = null
        for (create in sockets) {
            // No new attempt once the time is up, or after close().
            currentCoroutineContext().ensureActive()
            if (synchronized(lock) { closed }) throw IOException("the link was closed")
            try {
                connect(create)
                return@within
            } catch (e: IOException) {
                refusal = e
            }
        }
        throw refusal ?: IOException("nothing to connect to")
    }

    override suspend fun write(bytes: ByteArray) {
        val link = synchronized(lock) { socket } ?: throw IOException("the link is not open")
        within(writeLimitMs) { using(link) { link.output.write(bytes) } }
    }

    override fun close() {
        synchronized(lock) {
            closed = true
            socket.also { socket = null }
        }?.closeQuietly()
        // There is no reader to do this if the link never opened.
        received.close()
    }

    private suspend fun connect(create: () -> SppSocket) {
        val candidate = try {
            create()
        } catch (e: Exception) {
            throw asIoException(e)
        }
        using(candidate) { candidate.connect() }
        val wanted = synchronized(lock) {
            if (!closed) socket = candidate
            !closed
        }
        if (!wanted) {
            candidate.closeQuietly()
            throw IOException("closed while connecting")
        }
        // It ends with the socket, so nothing has to cancel it.
        blocking.launch { read(candidate) }
    }

    /** Closes the whole transport if [block] has not finished within [limitMs]. */
    private suspend fun within(limitMs: Long, block: suspend () -> Unit) {
        withTimeoutOrNull(limitMs) { block() } ?: run {
            close()
            throw IOException("the adapter did not answer in time")
        }
    }

    /** Runs the blocking [call] on [link], and closes the link if it fails or the caller stops waiting. */
    private suspend fun using(link: SppSocket, call: () -> Unit) {
        var succeeded = false
        try {
            blocking.async { runCatching(call) }.await()
                .onFailure { throw if (it is Exception) asIoException(it) else it }
            succeeded = true
        } finally {
            if (!succeeded) link.closeQuietly()
        }
    }

    private fun read(link: SppSocket) {
        val buffer = ByteArray(READ_BUFFER_BYTES)
        try {
            val input = link.input
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                received.trySend(buffer.copyOf(count))
            }
        } catch (_: Exception) {
            // A dropped link, a closed socket, and a revoked permission all end the stream. So does
            // anything else the platform throws. Nothing here suspends, so it is never a cancellation.
        } finally {
            received.close()
        }
    }
}

/** The callers of a transport expect nothing else. The platform's own message could hold an address. */
private fun asIoException(e: Exception): Exception = when (e) {
    is IOException, is CancellationException -> e
    is SecurityException -> IOException("Bluetooth permission was revoked")
    else -> IOException("the Bluetooth link failed")
}

private fun SppSocket.closeQuietly() {
    try {
        close()
    } catch (_: Exception) {
        // There is nothing more to do with it.
    }
}

// Lint cannot see that BluetoothSppTransport, the only caller, handles the SecurityException.
@SuppressLint("MissingPermission")
private fun rfcomm(device: BluetoothDevice, secure: Boolean): SppSocket {
    val socket = if (secure) {
        device.createRfcommSocketToServiceRecord(SERIAL_PORT)
    } else {
        device.createInsecureRfcommSocketToServiceRecord(SERIAL_PORT)
    }
    return object : SppSocket {
        override val input: InputStream get() = socket.inputStream
        override val output: OutputStream get() = socket.outputStream
        override fun connect() = socket.connect()
        override fun close() = socket.close()
    }
}
