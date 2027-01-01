package io.github.sdnick484.dipstick.android

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.sdnick484.dipstick.core.elm.ElmSession
import io.github.sdnick484.dipstick.core.guard.GuardedTransport
import io.github.sdnick484.dipstick.core.obd.HeaderKind
import io.github.sdnick484.dipstick.core.probe.Probe
import io.github.sdnick484.dipstick.core.probe.ProbeReport
import io.github.sdnick484.dipstick.core.probe.Scenario
import io.github.sdnick484.dipstick.core.transcript.Redactor
import io.github.sdnick484.dipstick.core.transcript.Transcript
import io.github.sdnick484.dipstick.core.transcript.TranscriptEntry
import io.github.sdnick484.dipstick.core.transcript.TranscriptHeader
import io.github.sdnick484.dipstick.core.transcript.TranscriptRecorder
import io.github.sdnick484.dipstick.core.transcript.VinLeakException
import io.github.sdnick484.dipstick.core.transport.Transport
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** [id] is an index into the paired list, which is all the rest of the app learns of an address. */
data class PairedDevice(val id: Int, val name: String)

sealed interface ScreenState {
    data class Blocked(val reason: String) : ScreenState

    data class Ready(val devices: List<PairedDevice>) : ScreenState

    data class Running(val scenario: Scenario, val progress: String, val exchanges: Int) : ScreenState

    /** [exportError] says what is missing from the export, or why there is none if [exportReady] is false. */
    data class Finished(val report: ProbeReport, val exportReady: Boolean, val exportError: String?) : ScreenState
}

interface BluetoothGateway {
    /** Null when Bluetooth can be used, or else what the user has to do. */
    fun status(): String?

    fun paired(): List<PairedDevice>

    /** The link to a device from the last [paired] list. */
    fun transportFor(deviceId: Int): Transport
}

private const val NOTHING_PAIRED = "Pair the adapter in Bluetooth settings first"
private const val REPLIES_LEFT_OUT = "Replies were left out of the export because it may contain the VIN"
private const val NOT_SAVED = "The export could not be saved"

/** Runs one scenario at a time and keeps only its redacted export. */
class ProbeViewModel(
    private val bluetooth: BluetoothGateway,
    private val exports: ExportStore,
    private val background: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 }, // monotonic milliseconds
) : ViewModel() {
    private val current = MutableStateFlow(look())

    val state: StateFlow<ScreenState> = current.asStateFlow()

    /** The saved export of the run that is [ScreenState.Finished], if there is one. */
    @Volatile
    var exportName: String? = null
        private set

    @Volatile
    private var stopRequested = false

    /** Looks at Bluetooth again, and leaves a finished run's report. Does nothing during a run. */
    fun refresh() = current.update { if (it is ScreenState.Running) it else look() }

    /** As [refresh], but keeps a finished run's report. For when the user comes back to the app. */
    fun recheck() = current.update {
        if (it is ScreenState.Running || it is ScreenState.Finished) it else look()
    }

    fun start(deviceId: Int, slot: String, scenario: Scenario) {
        if (current.value !is ScreenState.Ready) return
        bluetooth.status()?.let {
            current.value = ScreenState.Blocked(it)
            return
        }
        stopRequested = false
        exportName = null
        current.value = ScreenState.Running(scenario, "Connecting", exchanges = 0)
        viewModelScope.launch(background) { run(deviceId, slot, scenario) }
    }

    /** The run ends before its next command. */
    fun stop() {
        stopRequested = true
    }

    private fun look(): ScreenState {
        bluetooth.status()?.let { return ScreenState.Blocked(it) }
        val devices = bluetooth.paired()
        return if (devices.isEmpty()) ScreenState.Blocked(NOTHING_PAIRED) else ScreenState.Ready(devices)
    }

    /** The unredacted recording is local to this call, and goes with it. */
    private suspend fun run(deviceId: Int, slot: String, scenario: Scenario) {
        val recorder = TranscriptRecorder()
        val session = ElmSession(GuardedTransport(linkTo(deviceId)), clock) { exchange ->
            recorder.record(exchange)
            whileRunning { it.copy(exchanges = it.exchanges + 1) }
        }
        val probe = Probe(session, clock, { stopRequested }, { step -> whileRunning { it.copy(progress = step) } })
        val report = probe.run(scenario)
        val error = export(slot, report, recorder.entries, probe.headerKind)
        current.value = ScreenState.Finished(report, exportReady = exportName != null, exportError = error)
    }

    private fun linkTo(deviceId: Int): Transport = try {
        bluetooth.transportFor(deviceId)
    } catch (_: Exception) {
        NoLink // The probe reports a link that does not open.
    }

    private fun whileRunning(change: (ScreenState.Running) -> ScreenState) =
        current.update { if (it is ScreenState.Running) change(it) else it }

    /**
     * Saves the redacted transcript, or one with no replies if that may still hold the VIN. Returns what
     * went wrong, or null. Anything may be thrown here, and the run's report must outlast it.
     */
    private fun export(slot: String, report: ProbeReport, entries: List<TranscriptEntry>, kind: HeaderKind?): String? =
        try {
            val header = TranscriptHeader(
                slot = slot,
                scenario = report.scenario,
                app = "dipstick-probe ${BuildConfig.VERSION_NAME}+${BuildConfig.COMMIT}",
            )
            val encodedReport = Json.encodeToJsonElement(ProbeReport.serializer(), report).jsonObject
            val transcript = Transcript(header, entries, encodedReport)
            val prefix = "probe-$slot-${report.scenario}-"
            val name = "$prefix${exports.nextNumber(prefix)}"
            try {
                save("$name.jsonl", Redactor.export(transcript, kind))
                null
            } catch (_: VinLeakException) {
                save("$name$BLANKED.jsonl", Redactor.exportBlanked(transcript, kind))
                REPLIES_LEFT_OUT
            }
        } catch (_: Exception) {
            NOT_SAVED
        }

    private fun save(name: String, text: String) {
        exports.save(name, text)
        exportName = name
    }
}

/** Stands in for a device that cannot be reached at all. */
private object NoLink : Transport {
    override val incoming: ReceiveChannel<ByteArray> = Channel<ByteArray>().apply { close() }

    override suspend fun open() = throw IOException("no such device")

    override suspend fun write(bytes: ByteArray) = throw IOException("no such device")

    override fun close() = Unit
}
