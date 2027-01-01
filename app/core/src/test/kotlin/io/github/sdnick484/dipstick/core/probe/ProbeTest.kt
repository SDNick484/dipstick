package io.github.sdnick484.dipstick.core.probe

import io.github.sdnick484.dipstick.core.elm.ElmSession
import io.github.sdnick484.dipstick.core.guard.GuardedTransport
import io.github.sdnick484.dipstick.core.guard.RefusedCommandException
import io.github.sdnick484.dipstick.core.obd.HeaderKind
import io.github.sdnick484.dipstick.core.transcript.FAKE_VIN
import io.github.sdnick484.dipstick.core.transcript.Fault
import io.github.sdnick484.dipstick.core.transcript.Redactor
import io.github.sdnick484.dipstick.core.transcript.ReplayTransport
import io.github.sdnick484.dipstick.core.transcript.Transcript
import io.github.sdnick484.dipstick.core.transcript.TranscriptCodec
import io.github.sdnick484.dipstick.core.transcript.TranscriptEntry
import io.github.sdnick484.dipstick.core.transcript.TranscriptHeader
import io.github.sdnick484.dipstick.core.transcript.TranscriptRecorder
import io.github.sdnick484.dipstick.core.transport.Transport
import java.io.IOException
import kotlin.math.abs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProbeTest {
    private val setupWires = listOf("ATZ", "ATE0", "ATL0", "ATH1", "ATM0", "ATI", "AT@1")
    private val setupReplies = setupWires.map { reply(it, if (it == "ATI") "ELM327 v1.5" else "OK") }
    private val twoEcu = fixture("synthetic-can-two-ecu")
    private val ignitionOff = fixture("synthetic-ignition-off")
    private val cloneQuirks = fixture("synthetic-clone-quirks")

    private var refused = 0

    @AfterEach
    fun `nothing was refused`() = assertEquals(0, refused)

    private fun fixture(name: String): List<TranscriptEntry> {
        val text = checkNotNull(javaClass.getResource("/transcripts/$name.jsonl")).readText()
        return TranscriptCodec.decode(text).entries
    }

    private fun reply(tx: String, vararg lines: String) =
        TranscriptEntry(0, tx, lines.joinToString("") { "$it\r" } + "\r", "prompt", ms = 0)

    /** Sees everything written, and whether the link was closed. */
    private class Link(private val inner: Transport) : Transport by inner {
        val sent = mutableListOf<String>()
        var closed = false

        override suspend fun write(bytes: ByteArray) {
            sent += bytes.decodeToString().removeSuffix("\r")
            inner.write(bytes)
        }

        override fun close() {
            closed = true
            inner.close()
        }
    }

    private class Outcome(
        val report: ProbeReport,
        val headerKind: HeaderKind?,
        val sent: List<String>,
        val closed: Boolean,
        val recorded: List<TranscriptEntry>,
        val progress: List<String>,
    ) {
        fun rate(name: String) = report.rates.first { it.name == name }

        fun export(): String {
            val header = TranscriptHeader(slot = "A", scenario = report.scenario, app = "test")
            return Redactor.export(
                Transcript(header, recorded, Json.encodeToJsonElement(report).jsonObject),
                headerKind,
            )
        }
    }

    private suspend fun TestScope.probe(
        entries: List<TranscriptEntry>,
        scenario: Scenario = Scenario.FULL,
        faults: List<Fault> = emptyList(),
        limits: ProbeLimits = ProbeLimits(),
        stopWhen: (sent: List<String>) -> Boolean = { false },
    ): Outcome {
        val link = Link(ReplayTransport(entries, faults, strict = false, replyDelayMs = 40))
        val recorder = TranscriptRecorder()
        val progress = mutableListOf<String>()
        val session = ElmSession(GuardedTransport(link), { currentTime }, recorder::record)
        val probe = Probe(session, { currentTime }, { stopWhen(link.sent) }, progress::add)
        assertNull(probe.headerKind)
        val report = try {
            probe.run(scenario, limits)
        } catch (e: RefusedCommandException) {
            refused++
            throw e
        }
        return Outcome(report, probe.headerKind, link.sent, link.closed, recorder.entries, progress)
    }

    @Test
    fun `full probe on two ECUs`() = runTest {
        val run = probe(twoEcu)
        val report = run.report

        assertTrue(report.complete)
        assertNull(report.stoppedBecause)
        assertEquals(AdapterInfo("ELM327 v1.5", "OBDII to RS232 Interpreter"), report.adapter)
        assertEquals(VoltageStats(20, 14.1, 14.1, 25.0), report.voltage)
        assertEquals(ProtocolInfo("6", "AUTO, ISO 15765-4 (CAN 11/500)", "CAN_11", 40), report.protocol)
        assertEquals(HeaderKind.CAN_11, run.headerKind)
        assertNull(report.searchFailedAfterMs)

        assertEquals(listOf("7E8", "7E9"), report.ecus.map { it.ecu })
        assertTrue(0x0C in report.ecus[0].supported)
        assertTrue(listOf(0x21, 0x42, 0x46).all { it in report.ecus[0].supported })

        assertEquals(listOf("0900", "03", "07", "0A", "0600", "020200", "0902"), report.modes.keys.toList())
        assertEquals(setOf("data"), report.modes.values.toSet())
        assertEquals(
            mapOf("stored" to listOf("7E8:P0143"), "pending" to emptyList(), "permanent" to emptyList()),
            report.dtcs,
        )
        assertTrue(report.vinRead)
        assertTrue(ReadValue("7E8", 0x0C, "Engine speed", 1726.0, "rpm") in report.values)
        assertEquals(24, report.values.size) // 18 PIDs from 7E8 and 6 from 7E9
        assertTrue(report.timeline.isEmpty())
        assertTrue(run.closed)
    }

    @Test
    fun `rates on two ECUs`() = runTest {
        val run = probe(twoEcu)

        assertEquals(
            listOf("single", "single-count", "timing-auto2", "spaces-off", "multi-2", "multi-6", "cycle"),
            run.report.rates.map { it.name },
        )
        assertEquals(RateResult("single", true, 30, 30, emptyMap(), 40, 40, 25.0, 50.0), run.rate("single"))
        assertEquals(25.0, run.rate("single-count").valuesPerSecond) // one ECU answers
        assertEquals(100.0, run.rate("multi-2").valuesPerSecond)
        assertEquals(250.0, run.rate("multi-6").valuesPerSecond) // six values and four
        assertEquals(500, run.rate("cycle").requests) // 20 s at 40 ms each
        assertEquals(500, run.rate("cycle").ok)

        val sent = run.sent
        assertEquals(List(30) { "010C" }, sent.subList(sent.indexOf("ATAT2") + 1, sent.indexOf("ATAT1")))
        assertEquals(List(30) { "010C" }, sent.subList(sent.indexOf("ATS0") + 1, sent.indexOf("ATS1")))
        val cycle = sent.drop(sent.lastIndexOf("010C0D04050607") + 1)
        assertEquals(listOf("010C", "010D", "0104", "010C", "010D", "0105", "010C", "010D", "0106"), cycle.take(9))
    }

    @Test
    fun `the VIN is asked for last and only a reset follows`() = runTest {
        val run = probe(twoEcu)

        val wires = run.recorded.map { it.tx }
        assertEquals(listOf("0902", "ATZ"), wires.takeLast(2))
        assertEquals(listOf("0900"), wires.dropLast(2).filter { it.startsWith("09") })

        val exported = TranscriptCodec.decode(run.export()).entries
        val holders = exported.filter { Redactor.findVins(listOf(it)) == setOf(FAKE_VIN) }
        assertEquals(listOf("0902"), holders.map { it.tx })
        assertEquals(listOf("0902"), exported.filter { "54 45 53" in it.rx || "30 30 30" in it.rx }.map { it.tx })
    }

    @Test
    fun `report never holds the VIN`() = runTest {
        val run = probe(twoEcu)

        assertTrue(run.report.vinRead)
        assertFalse(FAKE_VIN in Json.encodeToString(run.report))
        assertTrue(run.progress.isNotEmpty())
        assertTrue(run.progress.none { FAKE_VIN in it || "ELM327" in it || "7E8" in it })
    }

    @Test
    fun `a value with endless decimals is rounded and exports`() = runTest {
        val run = probe(twoEcu)

        // The throttle reads 01, and 100.0 / 255 has 17 digits in a row.
        assertEquals(0.392, run.report.values.first { it.pid == 0x11 }.value)
        assertTrue("0.392" in run.export())
    }

    @Test
    fun `ignition off ends at the search with its duration`() = runTest {
        val run = probe(ignitionOff)

        assertFalse(run.report.complete)
        assertEquals("no ECU answered (ignition off?)", run.report.stoppedBecause)
        assertEquals(40L, run.report.searchFailedAfterMs)
        assertEquals(20, run.report.voltage?.reads)
        assertNull(run.report.protocol)
        assertNull(run.headerKind)
        assertTrue(run.report.rates.isEmpty())
        assertEquals("0100", run.sent.last()) // no 0902
        assertFalse(run.report.vinRead)
        assertTrue(run.closed)
    }

    @Test
    fun `a search that never ends is timed without the wait after it`() = runTest {
        val silent = ignitionOff.map { if (it.tx == "0100") it.copy(rx = "SEARCHING...", end = "timeout") else it }
        assertEquals(12_040L, probe(silent).report.searchFailedAfterMs)
    }

    @Test
    fun `ATTP0 unknown falls back to trying each protocol`() = runTest {
        val entries = twoEcu.filterNot { it.tx == "ATTP0" || it.tx == "ATDPN" } +
            listOf(reply("ATTP6", "OK"), reply("ATDPN", "6"))
        val run = probe(entries)

        assertEquals("6", run.report.protocol?.number)
        assertEquals(listOf("ATTP0", "ATTP6", "0100", "ATDPN"), run.sent.drop(27).take(4))
        assertTrue(run.report.complete)
    }

    @Test
    fun `every protocol is tried in order before giving up`() = runTest {
        val run = probe(ignitionOff.filterNot { it.tx == "ATTP0" })

        val order = listOf(6, 8, 7, 9, 2, 1, 3, 4, 5).flatMap { listOf("ATTP$it", "0100") }
        assertEquals(listOf("ATTP0") + order, run.sent.dropWhile { it != "ATTP0" })
        assertEquals(18 * 40L, run.report.searchFailedAfterMs)
    }

    @Test
    fun `clone quirks still give a complete report`() = runTest {
        val run = probe(cloneQuirks)

        assertTrue(run.report.complete)
        assertEquals(AdapterInfo("ELM327 v2.1", null), run.report.adapter)
        assertEquals("unknown", run.report.modes["0600"])
        assertEquals("no-data", run.report.modes["0A"])
        assertFalse("permanent" in run.report.dtcs) // not answered is not the same as no codes
        assertEquals(1726.0, run.report.values.first { it.pid == 0x0C }.value)
        assertEquals(
            RateResult("single-count", false, 3, 0, mapOf("unknown" to 3), 0, 0, 25.0, 0.0),
            run.rate("single-count"),
        )
        assertEquals(30, run.rate("multi-6").ok)
        assertTrue(run.report.vinRead)
        run.export()
    }

    @Test
    fun `a setting the adapter does not know is not measured`() = runTest {
        val run = probe(twoEcu.filterNot { it.tx == "ATAT2" })

        assertEquals(RateResult("timing-auto2", false, 0, 0, emptyMap(), 0, 0, 0.0, 0.0), run.rate("timing-auto2"))
        assertTrue("ATAT1" in run.sent)
        assertTrue(run.report.complete)
    }

    @Test
    fun `settings are restored when an experiment is abandoned or stopped`() = runTest {
        // 010C reads once for its value and 30 times for "single", then fails.
        val reads = twoEcu.first { it.tx == "010C" }
        val failing = twoEcu.filterNot { it.tx == "010C" } + List(31) { reads } + reply("010C", "NO DATA")
        val abandoned = probe(failing)
        assertFalse(abandoned.rate("spaces-off").supported)
        assertEquals(mapOf("no-data" to 3), abandoned.rate("spaces-off").failures)
        assertEquals(listOf("ATS0", "010C", "010C", "010C", "ATS1"), abandoned.sent.dropWhile { it != "ATS0" }.take(5))

        val stopped = probe(twoEcu) { sent -> "ATS0" in sent && sent.last() == "010C" }
        assertEquals("stopped by user", stopped.report.stoppedBecause)
        assertEquals(listOf("ATS0", "010C", "ATS1"), stopped.sent.takeLast(3))
        assertEquals(1, stopped.rate("spaces-off").requests)
    }

    @Test
    fun `no adapter answers`() = runTest {
        val run = probe(emptyList(), faults = List(50) { Fault.Stall(it) })

        assertFalse(run.report.complete)
        assertEquals("no adapter answered", run.report.stoppedBecause)
        assertEquals(listOf("ATZ", "ATI"), run.sent)
        assertTrue(currentTime <= 10_000, "took $currentTime ms")
        assertTrue(run.closed)
    }

    @Test
    fun `a link that is down from the start is no adapter`() = runTest {
        val dropped = probe(twoEcu, faults = listOf(Fault.Disconnect(0)))
        assertEquals("no adapter answered", dropped.report.stoppedBecause)

        val down = object : Transport by ReplayTransport(emptyList()) {
            override suspend fun open() = throw IOException("no such device")
        }
        val link = Link(down)
        val report = Probe(ElmSession(GuardedTransport(link), { currentTime }), { currentTime }).run(Scenario.FULL)
        assertEquals("no adapter answered", report.stoppedBecause)
        assertTrue(link.closed)
    }

    @Test
    fun `an adapter that misses the reset is asked who it is first`() = runTest {
        val run = probe(twoEcu, Scenario.STANDBY_CHECK, faults = listOf(Fault.Stall(0)))

        assertEquals(listOf("ATZ", "ATI", "ATE0", "ATL0", "ATH1", "ATM0", "AT@1", "ATRV"), run.sent)
        assertEquals("ELM327 v1.5", run.report.adapter?.identity)
        assertTrue(run.report.complete)
    }

    @Test
    fun `link lost mid-run keeps what was gathered`() = runTest {
        val run = probe(twoEcu, faults = listOf(Fault.Disconnect(25)))

        assertFalse(run.report.complete)
        assertEquals("link lost", run.report.stoppedBecause)
        assertNotNull(run.report.adapter)
        assertEquals(18, run.report.voltage?.reads) // exchanges 7 to 24
        assertEquals(26, run.sent.size)
        assertTrue(run.closed)
    }

    @Test
    fun `a partial run still exports`() = runTest {
        val early = probe(twoEcu, faults = listOf(Fault.Disconnect(25)))
        assertEquals(26, TranscriptCodec.decode(early.export()).entries.size)

        val late = probe(twoEcu, faults = listOf(Fault.Disconnect(60)))
        assertEquals("link lost", late.report.stoppedBecause)
        assertFalse("0902" in late.sent)
        assertFalse("0902" in late.report.modes)
        late.export()
    }

    @Test
    fun `stop request ends the run`() = runTest {
        val run = probe(twoEcu) { it.size >= 12 }

        assertFalse(run.report.complete)
        assertEquals("stopped by user", run.report.stoppedBecause)
        assertEquals(12, run.sent.size)
        assertEquals(5, run.report.voltage?.reads)
        assertTrue(run.closed)
    }

    @Test
    fun `a stop during the VIN request still resets the adapter`() = runTest {
        val run = probe(twoEcu) { it.lastOrNull() == "0902" }
        assertEquals(listOf("0902", "ATZ"), run.sent.takeLast(2))
        assertTrue(run.report.complete)
    }

    @Test
    fun `the link settles after an OBD request that timed out`() = runTest {
        val run = probe(
            twoEcu.map { if (it.tx == "0120") it.copy(end = "timeout") else it },
            limits = ProbeLimits(rateRequests = 3, cycleMs = 200),
        )
        val at = run.recorded.indexOfFirst { it.tx == "0120" }
        assertEquals("timeout", run.recorded[at].end)
        assertEquals(5_040L + 300, run.recorded[at + 1].t - run.recorded[at].t)
        assertTrue(run.report.complete)
    }

    @Test
    fun `start capture sends nothing but ATRV after setup`() = runTest {
        val run = probe(twoEcu, Scenario.START_CAPTURE)

        assertEquals(setupWires, run.sent.take(7))
        assertEquals(setOf("ATRV"), run.sent.drop(7).toSet())
        assertTrue(run.report.complete)
        assertNull(run.report.stoppedBecause)
        assertEquals(VoltageStats(2250, 14.1, 14.1, 25.0), run.report.voltage) // 90 s at 40 ms each
        assertEquals(2250, run.report.timeline.size)
        // The timeline uses the transcript's clock.
        assertEquals(run.recorded.drop(7).map { it.t }, run.report.timeline.map { it.t })
        assertEquals(TimelinePoint(280, "ATRV", "text", 14.1), run.report.timeline.first())
        run.export()
    }

    @Test
    fun `a stop is the normal end of a capture`() = runTest {
        val start = probe(twoEcu, Scenario.START_CAPTURE) { it.size >= 10 }
        assertTrue(start.report.complete)
        assertEquals("stopped by user", start.report.stoppedBecause)
        assertEquals(3, start.report.voltage?.reads)
        assertEquals(3, start.report.timeline.size)

        val shutdown = probe(twoEcu, Scenario.SHUTDOWN_CAPTURE) { it.size >= 20 }
        assertTrue(shutdown.report.complete)
        assertEquals("stopped by user", shutdown.report.stoppedBecause)
        assertEquals(20 - 11, shutdown.report.timeline.size) // after setup and the protocol
    }

    @Test
    fun `a stop leaves a standby check incomplete`() = runTest {
        val run = probe(twoEcu, Scenario.STANDBY_CHECK) { it.size >= 7 }
        assertFalse(run.report.complete)
        assertEquals("stopped by user", run.report.stoppedBecause)
    }

    @Test
    fun `a lost link leaves a capture incomplete`() = runTest {
        for (scenario in listOf(Scenario.START_CAPTURE, Scenario.SHUTDOWN_CAPTURE)) {
            val run = probe(twoEcu, scenario, faults = listOf(Fault.Disconnect(15)))
            assertFalse(run.report.complete, "$scenario")
            assertEquals("link lost", run.report.stoppedBecause, "$scenario")
            assertEquals("disconnected", run.report.timeline.last().kind, "$scenario")
        }
    }

    @Test
    fun `shutdown capture ends at its limit if the engine never stops`() = runTest {
        val run = probe(twoEcu, Scenario.SHUTDOWN_CAPTURE, limits = ProbeLimits(maxCaptureMs = 10_000))

        assertFalse(run.report.complete)
        assertEquals("capture limit reached", run.report.stoppedBecause)
        val timeline = run.report.timeline
        assertTrue(timeline.filter { it.wire == "010C" }.all { it.kind == "data" })
        val lasted = timeline.last().t - timeline.first().t
        assertTrue(abs(lasted - 10_000) <= 40, "lasted $lasted ms")
        assertTrue(run.closed)
    }

    @Test
    fun `shutdown capture ends at its limit while it waits out the silence`() = runTest {
        val entries = twoEcu.filterNot { it.tx == "010C" } + reply("010C", "NO DATA")
        val run = probe(entries, Scenario.SHUTDOWN_CAPTURE, limits = ProbeLimits(maxCaptureMs = 10_000))

        assertFalse(run.report.complete)
        assertEquals("capture limit reached", run.report.stoppedBecause)
    }

    @Test
    fun `shutdown capture stops a fixed time after the engine stops answering`() = runTest {
        val running = twoEcu.first { it.tx == "010C" }
        val entries = twoEcu.filterNot { it.tx == "010C" } + List(5) { running } + reply("010C", "NO DATA")
        val limits = ProbeLimits()
        val run = probe(entries, Scenario.SHUTDOWN_CAPTURE, limits = limits)

        val timeline = run.report.timeline
        assertEquals(listOf("010C", "ATRV", "010C", "ATRV"), timeline.take(4).map { it.wire })
        assertEquals(List(5) { 1726.0 }, timeline.filter { it.kind == "data" }.map { it.value })
        val firstSilence = timeline.first { it.kind == "no-data" }
        assertNull(firstSilence.value)
        val lasted = timeline.last().t - firstSilence.t
        assertTrue(abs(lasted - limits.shutdownCaptureMs) <= 40, "lasted $lasted ms")
        assertTrue(run.report.complete)
        assertNull(run.report.stoppedBecause)
        assertTrue(run.sent.none { it.startsWith("09") })
        run.export()
    }

    @Test
    fun `standby check`() = runTest {
        val entries = listOf(reply("ATZ", "ELM327 v1.5"), reply("ATI", "ELM327 v1.5"), reply("ATRV", "12.4V"))
        val run = probe(entries, Scenario.STANDBY_CHECK)

        assertTrue(run.report.complete)
        assertEquals(1, run.report.voltage?.reads)
        assertEquals(12.4, run.report.voltage?.min)
        assertEquals(setupWires + "ATRV", run.sent)
    }

    @Test
    fun `codes split over several legacy messages are joined per ECU`() = runTest {
        val entries = setupReplies + listOf(
            reply("ATTP0", "OK"),
            reply("0100", "48 6B 10 41 00 BE 3F A8 12 C5"),
            reply("ATDPN", "A2"),
            reply("ATDP", "AUTO, SAE J1850 VPW"),
            reply("010C", "48 6B 10 41 0C 1A F8 22"),
            reply(
                "03",
                "48 6B 10 43 01 43 01 71 00 00 B9",
                "48 6B 18 43 07 00 00 00 00 00 15",
                "48 6B 10 43 04 20 00 00 00 00 27",
            ),
        )
        val run = probe(entries, limits = ProbeLimits(rateRequests = 3, cycleMs = 1_000))

        assertEquals("LEGACY", run.report.protocol?.headerKind)
        assertEquals(listOf("10:P0143", "10:P0171", "10:P0420", "18:P0700"), run.report.dtcs["stored"])
        assertTrue(run.report.rates.none { it.name.startsWith("multi") })
        assertEquals(1726.0, run.report.values.first { it.pid == 0x0C }.value)
        assertTrue(run.report.complete)
    }

    @Test
    fun `a protocol the app cannot read still gives a complete report`() = runTest {
        val run = probe(twoEcu.map { if (it.tx == "ATDPN") reply("ATDPN", "AA") else it })

        assertEquals("A", run.report.protocol?.number)
        assertEquals("unknown", run.report.protocol?.headerKind)
        assertNull(run.headerKind)
        assertTrue(run.report.values.isEmpty())
        assertEquals(mapOf("undecoded" to 3), run.rate("single").failures)
        assertTrue(run.report.complete)
        run.export()
    }

    @Test
    fun `adapter text in the report is cut short`() = runTest {
        val long = "x y ".repeat(20).trim()
        val run = probe(twoEcu.map { if (it.tx in setOf("ATI", "AT@1", "ATDP")) reply(it.tx, long, "more") else it })

        assertEquals(AdapterInfo(long.take(40), long.take(40)), run.report.adapter)
        assertEquals(long.take(40), run.report.protocol?.description)
    }

    /** Written out, so that a command added to a scenario has to be added here too. */
    private val expectedWires: Map<Scenario, Regex> = run {
        val setup = "ATZ|ATI|ATE0|ATL0|ATH1|ATM0|AT@1"
        val search = "ATTP[0-9]|0100|ATDPN|ATDP"
        val bitmaps = "01[02468AC]0"
        val modes = "0900|03|07|0A|0600|020200|0902"
        val single = "01(?:0[13456789BCDF]|1[01F]|21|3[13]|4[26])"
        val rates = "010C1|ATAT[12]|ATS[01]|01(?:0[3456789BCDF]|1[01F]|33|4[26]){2,6}"
        mapOf(
            Scenario.STANDBY_CHECK to "$setup|ATRV",
            Scenario.START_CAPTURE to "$setup|ATRV",
            Scenario.SHUTDOWN_CAPTURE to "$setup|$search|010C|ATRV",
            Scenario.FULL to "$setup|ATRV|$search|$bitmaps|$modes|$single|$rates",
        ).mapValues { Regex(it.value) }
    }

    @Test
    fun `every scenario sends only the commands expected of it`() = runTest {
        for (entries in listOf(twoEcu, ignitionOff, cloneQuirks, setupReplies)) {
            for (scenario in Scenario.entries) {
                val run = probe(entries, scenario, limits = ProbeLimits(maxCaptureMs = 2_000))
                val expected = expectedWires.getValue(scenario)
                assertEquals(emptyList<String>(), run.sent.filterNot(expected::matches), "$scenario")
            }
        }
    }
}
