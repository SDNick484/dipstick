package io.github.sdnick484.dipstick.core.transport

import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private const val LIMIT_MS = 10_000L

/** Real sockets, so real time. */
class TcpTransportTest {
    private val loopback = InetAddress.getLoopbackAddress()
    private val server = ServerSocket(0, 1, loopback)
    private val transport = TcpTransport(loopback.hostAddress, server.localPort)
    private var accepted: Socket? = null

    @AfterEach
    fun tearDown() {
        transport.close()
        accepted?.close()
        server.close()
    }

    private suspend fun connect(): Socket {
        transport.open()
        return server.accept().also {
            it.soTimeout = LIMIT_MS.toInt()
            accepted = it
        }
    }

    private suspend fun assertIncomingClosed() {
        assertTrue(withTimeout(LIMIT_MS) { transport.incoming.receiveCatching() }.isClosed)
    }

    @Test
    fun `bytes go both ways`() = runBlocking<Unit> {
        val peer = connect()

        transport.write("ATZ\r".encodeToByteArray())
        assertArrayEquals("ATZ\r".encodeToByteArray(), peer.getInputStream().readNBytes(4))

        peer.getOutputStream().write("OK\r>".encodeToByteArray())
        var received = byteArrayOf()
        withTimeout(LIMIT_MS) {
            while (received.size < 4) received += transport.incoming.receive()
        }
        assertArrayEquals("OK\r>".encodeToByteArray(), received)
    }

    @Test
    fun `server closing the socket closes incoming`() = runBlocking<Unit> {
        connect().close()

        assertIncomingClosed()
    }

    @Test
    fun `close unblocks the reader and is safe to call twice`() = runBlocking<Unit> {
        val peer = connect()

        transport.close()
        transport.close()

        assertIncomingClosed()
        // The server sees the end of the stream only if the socket really closed.
        assertTrue(peer.getInputStream().read() == -1)
        assertThrows(IOException::class.java) { runBlocking { transport.write(byteArrayOf(0)) } }
    }

    @Test
    fun `close before open is safe and closes incoming`() = runBlocking<Unit> {
        transport.close()

        assertIncomingClosed()
    }

    @Test
    fun `open to a dead port throws IOException`() {
        val port = ServerSocket(0, 1, loopback).use { it.localPort }
        val dead = TcpTransport(loopback.hostAddress, port)

        assertThrows(IOException::class.java) { runBlocking { dead.open() } }
        dead.close()
    }
}
