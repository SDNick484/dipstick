package io.github.sdnick484.dipstick.android

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mostly in real time, because what matters is that blocking calls are let go of. */
@OptIn(ExperimentalCoroutinesApi::class)
class BluetoothSppTransportTest {
    private val hanging: FakeSocket.() -> Unit = { closing.await() }
    private val failing: FakeSocket.() -> Unit = { throw IOException("refused") }
    private val broken: FakeSocket.() -> Unit = { throw IllegalStateException("details") }

    /** Like a `BluetoothSocket`, closing it is what ends a blocked call. */
    private class FakeSocket(
        private val onConnect: FakeSocket.() -> Unit = {},
        private val onWrite: FakeSocket.() -> Unit = {},
        private val onInput: FakeSocket.() -> Unit = {},
    ) : SppSocket {
        val closing = CountDownLatch(1)
        val closed get() = closing.count == 0L
        val adapter = PipedOutputStream()
        val written = ByteArrayOutputStream()

        private val fromAdapter = PipedInputStream(adapter)
        override val input: InputStream get() = fromAdapter.also { onInput() }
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

    /** The sockets that were asked for, which is how many attempts there were. */
    private val created = mutableListOf<FakeSocket>()

    private fun factories(vararg sockets: FakeSocket): List<() -> SppSocket> =
        sockets.map { { it.also(created::add) } }

    private fun transport(vararg sockets: FakeSocket, connectLimitMs: Long = 1_000) =
        BluetoothSppTransport(factories(*sockets), connectLimitMs, writeLimitMs = 100)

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
    fun `a secure socket that fails at once is closed and the insecure one is used`() = test {
        val secure = FakeSocket(onConnect = failing)
        val insecure = FakeSocket()
        transport(secure, insecure).open()
        assertEquals(listOf(secure, insecure), created)
        assertTrue(secure.closed)
        assertFalse(insecure.closed)
    }

    /** In virtual time, with the limits the app uses. */
    @Test
    fun `a connect that never returns is closed after 10 s with no second attempt`() = runTest {
        val secure = FakeSocket(onConnect = hanging)
        val transport = BluetoothSppTransport(factories(secure, FakeSocket()))

        val failure = runCatching { transport.open() }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertEquals("the adapter did not answer in time", failure?.message)
        assertEquals(10_000L, currentTime)
        assertEquals(listOf(secure), created)
        assertTrue(secure.closed)
    }

    /** The budget is a tenth of the real one: a failure at 9 s leaves 1 s. */
    @Test
    fun `the insecure attempt gets only the time the secure one left`() {
        val secure = FakeSocket(onConnect = {
            Thread.sleep(900)
            throw IOException("refused")
        })
        val insecure = FakeSocket(onConnect = hanging)
        val transport = transport(secure, insecure, connectLimitMs = 1_000)

        val startedAt = System.nanoTime()
        assertEquals("the adapter did not answer in time", failure { transport.open() }.message)
        val tookMs = (System.nanoTime() - startedAt) / 1_000_000

        assertEquals(listOf(secure, insecure), created)
        assertTrue(insecure.closed)
        // A budget of its own would have made it 1900.
        assertTrue("took $tookMs ms", tookMs in 950..1_700)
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
    fun `any other exception from the socket is an IOException with a fixed message`() {
        val opening = failure { transport(FakeSocket(onConnect = broken)).open() }
        assertEquals("the Bluetooth link failed", opening.message)

        val creating = failure { BluetoothSppTransport(listOf({ error("details") })).open() }
        assertEquals("the Bluetooth link failed", creating.message)

        val transport = transport(FakeSocket(onWrite = broken))
        test { transport.open() }
        assertEquals("the Bluetooth link failed", failure { transport.write(byteArrayOf(1)) }.message)
    }

    @Test
    fun `any exception while reading ends the stream and nothing else`() {
        val uncaught = CopyOnWriteArrayList<Throwable>()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught += e }
        try {
            val transport = transport(FakeSocket(onInput = broken))
            test {
                transport.open()
                assertTrue(transport.incoming.receiveCatching().isClosed)
            }
            Thread.sleep(200) // The stream closes just before an exception would get out.
            assertEquals(emptyList<Throwable>(), uncaught)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
    }

    @Test
    fun `closing during the first attempt starts no second one`() {
        lateinit var transport: BluetoothSppTransport
        val secure = FakeSocket(onConnect = {
            transport.close()
            throw IOException("refused")
        })
        transport = transport(secure, FakeSocket())

        failure { transport.open() }
        assertEquals(listOf(secure), created)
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
        assertTrue(created.isEmpty())
    }
}
