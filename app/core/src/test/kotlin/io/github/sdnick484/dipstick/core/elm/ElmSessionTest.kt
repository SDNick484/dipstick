package io.github.sdnick484.dipstick.core.elm

import io.github.sdnick484.dipstick.core.guard.At
import io.github.sdnick484.dipstick.core.guard.GuardedTransport
import io.github.sdnick484.dipstick.core.guard.Mode01
import io.github.sdnick484.dipstick.core.testing.FakeTransport
import io.github.sdnick484.dipstick.core.transport.Transport
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ElmSessionTest {
    private val fake = FakeTransport()
    private val rpm = Mode01(listOf(0x0C))

    private fun TestScope.session(
        transport: Transport = fake,
        onExchange: (Exchange) -> Unit = {},
    ) = ElmSession(GuardedTransport(transport), { testScheduler.currentTime }, onExchange)

    @Test
    fun `reply ends at the prompt`() = runTest {
        val session = session()
        val pending = async { session.exchange(rpm) }
        runCurrent()
        fake.push("41 0C")
        fake.push(" 1A F8\r\r>")

        val exchange = pending.await()

        assertEquals(Reply.Data(listOf("41 0C 1A F8")), exchange.reply)
        assertEquals("41 0C 1A F8\r\r", exchange.raw)
        assertEquals("010C", exchange.wire)
        assertEquals(listOf("010C\r"), fake.written)
    }

    @Test
    fun `no prompt is a timeout with the partial text`() = runTest {
        val session = session()
        testScheduler.advanceTimeBy(1_000)
        val pending = async { session.exchange(rpm, timeoutMs = 500) }
        runCurrent()
        fake.push("7E8 04 41")

        val exchange = pending.await()

        assertEquals(Reply.Timeout("7E8 04 41"), exchange.reply)
        assertEquals("7E8 04 41", exchange.raw)
        assertEquals(1_000, exchange.sentAtMs)
        assertEquals(500, exchange.elapsedMs)
    }

    @Test
    fun `closed link is Disconnected not Timeout`() = runTest {
        val session = session()
        val pending = async { session.exchange(rpm) }
        runCurrent()
        fake.push("7E8 04")
        fake.closeIncoming()

        val exchange = pending.await()

        assertEquals(Reply.Disconnected, exchange.reply)
        assertEquals("7E8 04", exchange.raw)
        assertEquals(0, exchange.elapsedMs)
    }

    @Test
    fun `a failed write is Disconnected`() = runTest {
        val down = object : Transport by fake {
            override suspend fun write(bytes: ByteArray) = throw IOException("link down")
        }
        val seen = mutableListOf<Exchange>()
        val session = session(down) { seen += it }

        val exchange = session.exchange(rpm)

        assertEquals(Reply.Disconnected, exchange.reply)
        assertEquals("", exchange.raw)
        assertEquals(listOf(exchange), seen)
    }

    @Test
    fun `late bytes from the last command are discarded`() = runTest {
        val session = session()
        fake.push("OLD\r>")
        val pending = async { session.exchange(At.READ_VOLTAGE) }
        runCurrent()
        fake.push("12.4V\r\r>")

        assertEquals(Reply.Text(listOf("12.4V")), pending.await().reply)
    }

    @Test
    fun `a stray prompt before the reply is ignored`() = runTest {
        val session = session()
        val pending = async { session.exchange(At.READ_VOLTAGE) }
        runCurrent()
        fake.push(">")
        fake.push("\r12.4V\r\r>")

        assertEquals(Reply.Text(listOf("12.4V")), pending.await().reply)
    }

    @Test
    fun `a prompt with nothing before it and nothing after is a timeout`() = runTest {
        val session = session()
        val pending = async { session.exchange(At.READ_VOLTAGE, timeoutMs = 500) }
        runCurrent()
        fake.push(">")

        val exchange = pending.await()

        assertEquals(Reply.Timeout(""), exchange.reply)
        assertEquals(500, exchange.elapsedMs)
    }

    @Test
    fun `a stray non-ASCII byte does not disturb its neighbours`() = runTest {
        val link = Channel<ByteArray>(Channel.UNLIMITED)
        val high = object : Transport by fake {
            override val incoming: ReceiveChannel<ByteArray> get() = link

            override suspend fun write(bytes: ByteArray) {
                // 0xC3 would start a two byte sequence in UTF-8 and swallow the prompt.
                link.send("12.4V\r".encodeToByteArray() + byteArrayOf(0xC3.toByte(), '>'.code.toByte()))
            }
        }

        val exchange = session(high).exchange(At.READ_VOLTAGE)

        assertEquals("12.4V\r\u00C3", exchange.raw)
        assertEquals(Reply.Text(listOf("12.4V", "\u00C3")), exchange.reply)
    }

    @Test
    fun `onExchange sees every exchange, failures included`() = runTest {
        val seen = mutableListOf<Exchange>()
        val session = session { seen += it }
        val answered = async { session.exchange(rpm) }
        runCurrent()
        fake.push("NO DATA\r\r>")
        answered.await()
        session.exchange(rpm, timeoutMs = 100)
        fake.closeIncoming()
        session.exchange(rpm)

        assertEquals(listOf("no-data", "timeout", "disconnected"), seen.map { it.reply.kind })
    }

    @Test
    fun `settle discards what arrives before and during it`() = runTest {
        val seen = mutableListOf<Exchange>()
        val session = session { seen += it }
        fake.push("OLD\r>")
        val settling = async { session.settle(quietMs = 300, maxMs = 2_000) }
        testScheduler.advanceTimeBy(200)
        fake.push("LATE\r>")
        settling.await()

        assertEquals(500, testScheduler.currentTime) // 300 ms after the last byte
        assertEquals(emptyList<Exchange>(), seen)

        val pending = async { session.exchange(At.READ_VOLTAGE) }
        runCurrent()
        fake.push("12.4V\r\r>")
        assertEquals("12.4V\r\r", pending.await().raw)
    }

    @Test
    fun `settle on a quiet link takes quietMs`() = runTest {
        session().settle()
        assertEquals(300, testScheduler.currentTime)
    }

    @Test
    fun `settle gives up at maxMs when bytes keep coming`() = runTest {
        val chatter = launch {
            while (true) {
                fake.push("x")
                delay(70)
            }
        }
        session().settle(quietMs = 300, maxMs = 2_000)
        chatter.cancel()

        assertEquals(2_000, testScheduler.currentTime)
    }

    @Test
    fun `settle on a closed link returns and the next exchange is Disconnected`() = runTest {
        val session = session()
        fake.closeIncoming()
        session.settle()

        assertEquals(0, testScheduler.currentTime)
        assertEquals(Reply.Disconnected, session.exchange(rpm).reply)
    }
}
