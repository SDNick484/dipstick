package io.github.sdnick484.dipstick.core.probe

import io.github.sdnick484.dipstick.core.elm.ElmSession
import io.github.sdnick484.dipstick.core.elm.Reply
import io.github.sdnick484.dipstick.core.elm.classify
import io.github.sdnick484.dipstick.core.guard.GuardedTransport
import io.github.sdnick484.dipstick.core.obd.HeaderKind
import io.github.sdnick484.dipstick.core.obd.Parsed
import io.github.sdnick484.dipstick.core.obd.decodeVin
import io.github.sdnick484.dipstick.core.obd.parseData
import io.github.sdnick484.dipstick.core.transcript.FAKE_VIN
import io.github.sdnick484.dipstick.core.transcript.Redactor
import io.github.sdnick484.dipstick.core.transcript.Transcript
import io.github.sdnick484.dipstick.core.transcript.TranscriptCodec
import io.github.sdnick484.dipstick.core.transcript.TranscriptEntry
import io.github.sdnick484.dipstick.core.transcript.TranscriptHeader
import io.github.sdnick484.dipstick.core.transcript.TranscriptRecorder
import io.github.sdnick484.dipstick.core.transport.TcpTransport
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable

/** Fewer repeats than a car run, so that this takes seconds and not minutes. */
private val limits = ProbeLimits(voltageReads = 5, rateRequests = 10, cycleMs = 3_000)

/** Runs the whole probe against ELM327-emulator at `DIPSTICK_EMULATOR` (host:port), in real time. */
@EnabledIfEnvironmentVariable(named = "DIPSTICK_EMULATOR", matches = ".+")
class EmulatorProbeTest {
    @Test
    fun `full probe against the emulator`() = runBlocking<Unit> {
        val address = System.getenv("DIPSTICK_EMULATOR")
        val transport = TcpTransport(address.substringBeforeLast(':'), address.substringAfterLast(':').toInt())
        val recorder = TranscriptRecorder()
        val session = ElmSession(GuardedTransport(transport), System::currentTimeMillis, recorder::record)
        val probe = Probe(session, System::currentTimeMillis)

        // A refused command would end it early, as an internal error.
        val report = withTimeout(300_000) { probe.run(Scenario.FULL, limits) }

        assertTrue(report.complete, "stopped because: ${report.stoppedBecause}")
        assertTrue(report.adapter?.identity.orEmpty().startsWith("ELM327"))
        assertNotNull(report.protocol)
        assertTrue(report.ecus.isNotEmpty())
        assertTrue(report.values.any { it.pid == 0x0C }, "no engine speed")
        assertTrue(report.vinRead)

        // The VIN is learned from the unredacted recording, so that none is written here.
        val kind = checkNotNull(probe.headerKind)
        val vin = checkNotNull(vinIn(recorder.entries, kind)) { "no VIN to look for" }
        assertFalse(vin == FAKE_VIN)

        val header = TranscriptHeader(slot = "A", scenario = report.scenario, app = "test")
        val transcript = Transcript(header, recorder.entries, Json.encodeToJsonElement(report).jsonObject)
        val exported = Redactor.export(transcript, kind)

        // No assertion here prints the export or the VIN.
        val hex = vin.map { "%02X".format(it.code) }
        for (form in listOf(vin, hex.joinToString(""), hex.joinToString(" "))) {
            assertFalse(exported.contains(form, ignoreCase = true), "the export holds the VIN")
        }
        // Frame headers split the VIN's bytes, so also rebuild the reply that carried it.
        assertTrue(vinIn(TranscriptCodec.decode(exported).entries, kind) == FAKE_VIN, "the export's 0902 reply was not redacted")
    }

    private fun vinIn(entries: List<TranscriptEntry>, kind: HeaderKind): String? {
        val entry = entries.single { it.tx == "0902" }
        val lines = (classify(entry.tx, entry.rx) as? Reply.Data)?.lines ?: return null
        return (parseData(lines, kind) as? Parsed.Messages)?.messages?.let(::decodeVin)
    }
}
