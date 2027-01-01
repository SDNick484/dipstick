package io.github.sdnick484.dipstick.core.transcript

import io.github.sdnick484.dipstick.core.elm.ElmSession
import io.github.sdnick484.dipstick.core.elm.Reply
import io.github.sdnick484.dipstick.core.guard.At
import io.github.sdnick484.dipstick.core.guard.GuardedTransport
import io.github.sdnick484.dipstick.core.guard.Mode01
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

@OptIn(ExperimentalCoroutinesApi::class)
class ReplayTransportTest {
    private val rpm = Mode01(listOf(0x0C))
    private val speed = Mode01(listOf(0x0D))

    private val entries = listOf(
        TranscriptEntry(0, "ATI", "ELM327 v1.5\r\r", "prompt", ms = 0),
        TranscriptEntry(10, "010C", "7E8 04 41 0C 1A F8 \r\r", "prompt", ms = 0),
        TranscriptEntry(20, "010D", "7E8 03", "timeout", ms = 0),
        TranscriptEntry(30, "010C", "7E8 04 41 0C 00 00 \r\r", "prompt", ms = 0),
    )

    private fun data(line: String) = Reply.Data(listOf(line))

    private fun TestScope.session(transport: ReplayTransport) =
        ElmSession(GuardedTransport(transport), { currentTime })

    @Test
    fun `strict replay answers in order`() = runTest {
        val recorder = TranscriptRecorder()
        val session = ElmSession(GuardedTransport(ReplayTransport(entries)), { currentTime }, recorder::record)
        session.open()

        assertEquals(Reply.Text(listOf("ELM327 v1.5")), session.exchange(At.IDENTIFY).reply)
        assertEquals(data("7E8 04 41 0C 1A F8"), session.exchange(rpm).reply)
        assertEquals(Reply.Timeout("7E8 03"), session.exchange(speed, timeoutMs = 100).reply)
        assertEquals(data("7E8 04 41 0C 00 00"), session.exchange(rpm).reply)
        assertEquals(entries.map { Triple(it.tx, it.rx, it.end) }, recorder.entries.map { Triple(it.tx, it.rx, it.end) })
    }

    @Test
    fun `strict replay fails on an unexpected command`() = runTest {
        val session = session(ReplayTransport(entries))
        assertThrows<ReplayMismatch> { session.exchange(rpm) }

        val past = session(ReplayTransport(entries.take(1)))
        past.exchange(At.IDENTIFY)
        assertThrows<ReplayMismatch> { past.exchange(At.IDENTIFY) }
    }

    @Test
    fun `loose replay answers by command and says unknown otherwise`() = runTest {
        val session = session(ReplayTransport(entries, strict = false))

        assertEquals(data("7E8 04 41 0C 1A F8"), session.exchange(rpm).reply)
        assertEquals(data("7E8 04 41 0C 00 00"), session.exchange(rpm).reply)
        assertEquals(data("7E8 04 41 0C 00 00"), session.exchange(rpm).reply) // the last one repeats
        assertEquals(data("7E8 04 41 0C 00 00"), session.exchange(rpm).reply)
        assertEquals(Reply.Text(listOf("ELM327 v1.5")), session.exchange(At.IDENTIFY).reply)
        assertEquals(Reply.Unknown, session.exchange(Mode01(listOf(0x05))).reply) // never in the transcript
    }

    @Test
    fun `replies take replyDelayMs`() = runTest {
        val session = session(ReplayTransport(entries, replyDelayMs = 40))
        assertEquals(40, session.exchange(At.IDENTIFY).elapsedMs)
        assertEquals(40, currentTime)
    }

    @Test
    fun `Cut delivers the first keepChars and no prompt`() = runTest {
        val session = session(ReplayTransport(entries, listOf(Fault.Cut(at = 1, keepChars = 6)), strict = true))
        session.exchange(At.IDENTIFY)
        assertEquals(Reply.Timeout("7E8 04"), session.exchange(rpm, timeoutMs = 100).reply)
    }

    @Test
    fun `Stall gives a Timeout with empty partial`() = runTest {
        val session = session(ReplayTransport(entries, listOf(Fault.Stall(at = 0))))
        assertEquals(Reply.Timeout(""), session.exchange(At.IDENTIFY, timeoutMs = 100).reply)
        assertEquals(data("7E8 04 41 0C 1A F8"), session.exchange(rpm).reply)
    }

    @Test
    fun `Garbage replaces the reply`() = runTest {
        val session = session(ReplayTransport(entries.drop(1), listOf(Fault.Garbage(0, "xyz!\r\r"))))
        assertEquals(Reply.Garbled(listOf("xyz!")), session.exchange(rpm).reply)
    }

    @Test
    fun `Disconnect closes the link`() = runTest {
        val transport = ReplayTransport(entries, listOf(Fault.Disconnect(at = 0)))
        val session = session(transport)
        assertEquals(Reply.Disconnected, session.exchange(At.IDENTIFY).reply)
        assertEquals(Reply.Disconnected, session.exchange(rpm).reply)
        assertThrows<IOException> { GuardedTransport(transport).send(rpm) }
    }

    @Test
    fun `a closed entry delivers its text and closes the link`() = runTest {
        val transport = ReplayTransport(listOf(TranscriptEntry(0, "010C", "7E8 04", "closed", ms = 0)))
        val session = session(transport)
        val exchange = session.exchange(rpm)
        assertEquals("7E8 04" to Reply.Disconnected, exchange.raw to exchange.reply)
        assertThrows<IOException> { GuardedTransport(transport).send(rpm) }
    }

    @Test
    fun `nothing can be written after close`() = runTest {
        val transport = ReplayTransport(entries)
        transport.close()
        assertThrows<IOException> { GuardedTransport(transport).send(At.IDENTIFY) }
    }
}
