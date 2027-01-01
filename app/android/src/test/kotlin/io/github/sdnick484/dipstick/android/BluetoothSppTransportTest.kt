package io.github.sdnick484.dipstick.android

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** In real time, because what matters is that blocking calls are let go of. */
class BluetoothSppTransportTest {
    private val hanging: FakeSocket.() -> Unit = { closing.await() }
    private val failing: FakeSocket.() -> Unit = { throw IOException("refused") }

    /** Like a `BluetoothSocket`, closing it is what ends a blocked call. */
    private class FakeSocket(
        private val onConnect: FakeSocket.() -> Unit = {},
        private val onWrite: FakeSocket.() -> Unit = {},
    ) : SppSocket {
        val closing = CountDownLatch(1)
        val closed get() = closing.count == 0L
        val adapter = PipedOutputStream()
        val written = ByteArrayOutputStream()

        override val input: InputStream = PipedInputStream(adapter)
        override val output = object : OutputStream() {
            override fun write(byte: Int) = error("one byte at a time")
            override fun write(bytes: ByteArray) {
                onWrite()
                written.writeBytes(bytes)
            }
        }

        override fun connect() = onConnect()
        override fun close() {
            closing.countDown()
            adapter.close()
        }
    }

    private fun transport(vararg sockets: FakeSocket) =
        BluetoothSppTransport(sockets.map { { it } }, connectLimitMs = 100, writeLimitMs = 100)

    /** Fails, rather than hangs, if a call never returns. */
    private fun test(block: suspend () -> Unit) = runBlocking { withTimeout(10_000) { block() } }

    private fun failure(block: suspend () -> Unit): IOException =
        assertThrows(IOException::class.java) { test(block) }

    @Test
    fun `bytes go both ways until the link drops`() = test {
        val socket = FakeSocket()
        val transport = transport(socket)
        transport.open()

        transport.write("ATI\r".encodeToByteArray())
        assertArrayEquals("ATI\r".encodeToByteArray(), socket.written.toByteArray())

        socket.adapter.write("OK>".encodeToByteArray())
        socket.adapter.flush()
        assertEquals("OK>", transport.incoming.receive().decodeToString())

        socket.adapter.close()
        assertTrue(transport.incoming.receiveCatching().isClosed)
    }

    @Test
    fun `a secure socket that fails is closed and the insecure one is used`() = test {
        val secure = FakeSocket(onConnect = failing)
        val insecure = FakeSocket()
        transport(secure, insecure).open()
        assertTrue(secure.closed)
        assertFalse(insecure.closed)
    }

    @Test
    fun `a connect that never returns is closed and given up`() {
        val sockets = List(2) { FakeSocket(onConnect = hanging) }
        failure { transport(*sockets.toTypedArray()).open() }
        assertTrue(sockets.all { it.closed })
    }

    @Test
    fun `a write that never returns closes the link`() {
        val socket = FakeSocket(onWrite = hanging)
        val transport = transport(socket)
        test { transport.open() }
        failure { transport.write(byteArrayOf(1)) }
        assertTrue(socket.closed)
        test { assertTrue(transport.incoming.receiveCatching().isClosed) }
    }

    @Test
    fun `a revoked permission is an IOException with a fixed message`() {
        val revoked: FakeSocket.() -> Unit = { throw SecurityException("details") }
        val opening = failure { transport(FakeSocket(onConnect = revoked)).open() }
        assertEquals("Bluetooth permission was revoked", opening.message)

        val transport = transport(FakeSocket(onWrite = revoked))
        test { transport.open() }
        assertEquals("Bluetooth permission was revoked", failure { transport.write(byteArrayOf(1)) }.message)
    }

    @Test
    fun `close works before open and twice`() {
        val socket = FakeSocket()
        val transport = transport(socket)
        transport.close()
        transport.close()
        test { assertTrue(transport.incoming.receiveCatching().isClosed) }
        failure { transport.open() }
        failure { transport.write(byteArrayOf(1)) }
        assertTrue(socket.written.size() == 0)
    }
}
