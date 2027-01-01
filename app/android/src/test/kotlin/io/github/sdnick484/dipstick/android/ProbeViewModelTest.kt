package io.github.sdnick484.dipstick.android

import io.github.sdnick484.dipstick.core.probe.Scenario
import io.github.sdnick484.dipstick.core.transcript.ReplayTransport
import io.github.sdnick484.dipstick.core.transcript.TranscriptCodec
import io.github.sdnick484.dipstick.core.transcript.TranscriptEntry
import io.github.sdnick484.dipstick.core.transport.Transport
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private const val NO_PERMISSION = "Allow Nearby devices for Dipstick in Settings"

/** Looks like a VIN and is not one. */
private const val VIN_LIKE = "REALV1N1234567890"

private val oneEcu = """
    {"v":1,"kind":"dipstick-probe","slot":"A","scenario":"full","app":"synthetic"}
    {"t":0,"tx":"ATZ","rx":"\r\rELM327 v1.5\r\r","end":"prompt","ms":40}
    {"t":0,"tx":"ATE0","rx":"OK\r\r","end":"prompt","ms":40}
    {"t":0,"tx":"ATL0","rx":"OK\r\r","end":"prompt","ms":40}
    {"t":0,"tx":"ATH1","rx":"OK\r\r","end":"prompt","ms":40}
    {"t":0,"tx":"ATM0","rx":"OK\r\r","end":"prompt","ms":40}
    {"t":0,"tx":"ATI","rx":"ELM327 v1.5\r\r","end":"prompt","ms":40}
    {"t":0,"tx":"AT@1","rx":"OBDII to RS232 Interpreter\r\r","end":"prompt","ms":40}
    {"t":0,"tx":"ATRV","rx":"14.1V\r\r","end":"prompt","ms":40}
    {"t":0,"tx":"ATTP0","rx":"OK\r\r","end":"prompt","ms":40}
    {"t":0,"tx":"ATDPN","rx":"A6\r\r","end":"prompt","ms":40}
    {"t":0,"tx":"ATDP","rx":"AUTO, ISO 15765-4 (CAN 11/500)\r\r","end":"prompt","ms":40}
    {"t":0,"tx":"0100","rx":"7E8 06 41 00 00 18 00 00 \r\r","end":"prompt","ms":40}
    {"t":0,"tx":"010C","rx":"7E8 04 41 0C 1A F8 \r\r","end":"prompt","ms":40}
    {"t":0,"tx":"010D","rx":"7E8 03 41 0D 00 \r\r","end":"prompt","ms":40}
    {"t":0,"tx":"0902","rx":"7E8 10 14 49 02 01 54 45 53 \r7E8 21 54 56 31 4E 30 30 30 \r7E8 22 30 30 30 30 30 30 30 \r\r","end":"prompt","ms":40}
""".trimIndent()

@OptIn(ExperimentalCoroutinesApi::class)
class ProbeViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val scheduler = dispatcher.scheduler
    private val entries = TranscriptCodec.decode(oneEcu).entries
    private val bluetooth = FakeBluetooth(entries)
    private val exports = FakeExports()

    @Before
    fun setMain() = Dispatchers.setMain(dispatcher)

    @After
    fun resetMain() = Dispatchers.resetMain()

    private class FakeBluetooth(entries: List<TranscriptEntry>) : BluetoothGateway {
        var status: String? = null
        var devices = listOf(PairedDevice(0, "OBDII-secret"))
        var connect: () -> Transport = { ReplayTransport(entries, strict = false, replyDelayMs = 40) }
        var connections = 0

        override fun status() = status
        override fun paired() = devices
        override fun transportFor(deviceId: Int): Transport {
            connections++
            return connect()
        }
    }

    private class FakeExports : ExportStore {
        val saved = linkedMapOf<String, String>()
        var failure: Exception? = null

        override fun nextNumber(prefix: String) = saved.keys.count { it.startsWith(prefix) } + 1
        override fun save(name: String, text: String) {
            failure?.let { throw it }
            check(name !in saved)
            saved[name] = text
        }
    }

    private fun viewModel() = ProbeViewModel(bluetooth, exports, dispatcher) { scheduler.currentTime }

    private fun ProbeViewModel.finish(): ScreenState.Finished {
        scheduler.advanceUntilIdle()
        return state.value as ScreenState.Finished
    }

    @Test
    fun `bluetooth off is Blocked with its reason`() {
        bluetooth.status = "Bluetooth is off"
        val viewModel = viewModel()
        assertEquals(ScreenState.Blocked("Bluetooth is off"), viewModel.state.value)

        bluetooth.status = null
        viewModel.refresh()
        assertEquals(ScreenState.Ready(bluetooth.devices), viewModel.state.value)
    }

    @Test
    fun `permission denied is Blocked and start does nothing`() {
        bluetooth.status = NO_PERMISSION
        val viewModel = viewModel()
        viewModel.start(0, "A", Scenario.FULL)
        scheduler.advanceUntilIdle()

        assertEquals(ScreenState.Blocked(NO_PERMISSION), viewModel.state.value)
        assertEquals(0, bluetooth.connections)
        assertTrue(exports.saved.isEmpty())
    }

    @Test
    fun `bluetooth turned off after Ready is Blocked at start`() {
        val viewModel = viewModel()
        bluetooth.status = "Bluetooth is off"
        viewModel.start(0, "A", Scenario.FULL)
        scheduler.advanceUntilIdle()

        assertEquals(ScreenState.Blocked("Bluetooth is off"), viewModel.state.value)
        assertEquals(0, bluetooth.connections)
    }

    @Test
    fun `no paired devices is Blocked`() {
        bluetooth.devices = emptyList()
        assertEquals(
            ScreenState.Blocked("Pair the adapter in Bluetooth settings first"),
            viewModel().state.value,
        )
    }

    @Test
    fun `a run goes Ready, Running, Finished and saves an export`() {
        val viewModel = viewModel()
        assertEquals(ScreenState.Ready(bluetooth.devices), viewModel.state.value)

        viewModel.start(0, "A", Scenario.FULL)
        assertEquals(ScreenState.Running(Scenario.FULL, "Connecting", 0), viewModel.state.value)
        scheduler.advanceTimeBy(700) // 300 ms to settle, then 40 ms for each command
        assertEquals(
            ScreenState.Running(Scenario.FULL, "Reading the battery voltage", 9),
            viewModel.state.value,
        )

        val finished = viewModel.finish()
        assertTrue(finished.report.complete)
        assertTrue(finished.report.vinRead)
        assertTrue(finished.exportReady)
        assertNull(finished.exportError)
        assertEquals(setOf("probe-A-full-1.jsonl"), exports.saved.keys)
        assertEquals("probe-A-full-1.jsonl", viewModel.exportName)

        val saved = TranscriptCodec.decode(exports.saved.values.single())
        assertEquals("A", saved.header.slot)
        assertEquals("full", saved.header.scenario)
        val commit = System.getenv("DIPSTICK_COMMIT")?.take(7) ?: "local"
        assertEquals("dipstick-probe 0.0.1+$commit", saved.header.app)
        assertEquals("ATZ", saved.entries.first().tx)
        assertNotNull(saved.report)
    }

    @Test
    fun `the next run of the same slot and scenario gets the next number`() {
        val viewModel = viewModel()
        for (slot in listOf("A", "A", "B")) {
            viewModel.start(0, slot, Scenario.STANDBY_CHECK)
            viewModel.finish()
            viewModel.refresh()
        }
        assertEquals(
            listOf("probe-A-standby_check-1.jsonl", "probe-A-standby_check-2.jsonl", "probe-B-standby_check-1.jsonl"),
            exports.saved.keys.toList(),
        )
    }

    @Test
    fun `the saved export has no device name`() {
        val viewModel = viewModel()
        viewModel.start(0, "A", Scenario.FULL)
        viewModel.finish()
        assertFalse("OBDII-secret" in exports.saved.values.single())
    }

    @Test
    fun `stop during a run finishes with stopped by user and still saves`() {
        val viewModel = viewModel()
        viewModel.start(0, "A", Scenario.FULL)
        scheduler.advanceTimeBy(700)
        viewModel.stop()

        val finished = viewModel.finish()
        assertEquals("stopped by user", finished.report.stoppedBecause)
        assertFalse(finished.report.complete)
        assertTrue(finished.exportReady)
        assertEquals(setOf("probe-A-full-1.jsonl"), exports.saved.keys)

        // The stop was for that run only.
        viewModel.refresh()
        viewModel.start(0, "A", Scenario.STANDBY_CHECK)
        assertTrue(viewModel.finish().report.complete)
    }

    @Test
    fun `stop is the normal end of a capture`() {
        val viewModel = viewModel()
        viewModel.start(0, "A", Scenario.START_CAPTURE)
        scheduler.advanceTimeBy(5_000)
        viewModel.stop()

        val report = viewModel.finish().report
        assertEquals("stopped by user", report.stoppedBecause)
        assertTrue(report.complete)
    }

    @Test
    fun `a second start or a refresh while running is ignored`() {
        val viewModel = viewModel()
        viewModel.start(0, "A", Scenario.FULL)
        scheduler.advanceTimeBy(700)
        viewModel.start(0, "B", Scenario.START_CAPTURE)
        viewModel.refresh()
        assertEquals(Scenario.FULL, (viewModel.state.value as ScreenState.Running).scenario)

        viewModel.finish()
        assertEquals(1, bluetooth.connections)
        assertEquals(setOf("probe-A-full-1.jsonl"), exports.saved.keys)
    }

    @Test
    fun `coming back to the app changes nothing while running or finished`() {
        val viewModel = viewModel()
        viewModel.start(0, "A", Scenario.FULL)
        scheduler.advanceTimeBy(700)
        val running = viewModel.state.value
        assertTrue(running is ScreenState.Running)
        viewModel.recheck()
        assertEquals(running, viewModel.state.value)

        val finished = viewModel.finish()
        viewModel.recheck()
        assertEquals(finished, viewModel.state.value)
        assertEquals("probe-A-full-1.jsonl", viewModel.exportName)

        viewModel.refresh() // The user asks for a new run.
        assertEquals(ScreenState.Ready(bluetooth.devices), viewModel.state.value)
    }

    @Test
    fun `coming back to the app looks at Bluetooth again`() {
        bluetooth.status = "Bluetooth is off"
        val viewModel = viewModel()
        bluetooth.status = null
        viewModel.recheck()
        assertEquals(ScreenState.Ready(bluetooth.devices), viewModel.state.value)

        bluetooth.status = NO_PERMISSION
        viewModel.recheck()
        assertEquals(ScreenState.Blocked(NO_PERMISSION), viewModel.state.value)
    }

    @Test
    fun `a VIN leak exports without the replies and says so`() {
        // ATI is quoted in the report, which then has to go too. ATE0 is not.
        for ((number, leak) in listOf("ATI", "ATE0").withIndex()) {
            val leaky = entries.map { if (it.tx == leak) it.copy(rx = "$VIN_LIKE\r\r") else it }
            bluetooth.connect = { ReplayTransport(leaky, strict = false, replyDelayMs = 40) }
            val viewModel = viewModel()
            viewModel.start(0, "A", Scenario.STANDBY_CHECK)

            val finished = viewModel.finish()
            assertTrue(finished.exportReady)
            assertEquals(
                "Replies were left out of the export because it may contain the VIN",
                finished.exportError,
            )
            val name = "probe-A-standby_check-${number + 1}-blanked.jsonl"
            assertEquals(name, viewModel.exportName)
            assertEquals(name, exports.saved.keys.last())

            val text = exports.saved.getValue(name)
            assertFalse(VIN_LIKE in text)
            val saved = TranscriptCodec.decode(text)
            assertEquals(List(8) { "[redacted]" }, saved.entries.map { it.rx })
            assertEquals("ATZ", saved.entries.first().tx)
            assertEquals(leak == "ATE0", saved.report != null)
        }
    }

    @Test
    fun `a blanked export that cannot be saved says so`() {
        val leaky = entries.map { if (it.tx == "ATE0") it.copy(rx = "$VIN_LIKE\r\r") else it }
        bluetooth.connect = { ReplayTransport(leaky, strict = false, replyDelayMs = 40) }
        exports.failure = IOException("no space")
        val viewModel = viewModel()
        viewModel.start(0, "A", Scenario.STANDBY_CHECK)

        val finished = viewModel.finish()
        assertFalse(finished.exportReady)
        assertEquals("The export could not be saved", finished.exportError)
    }

    @Test
    fun `an unexpected exception during a run still saves an export`() {
        bluetooth.connect = {
            val replay = ReplayTransport(entries, strict = false, replyDelayMs = 40)
            var written = 0
            object : Transport by replay {
                override suspend fun write(bytes: ByteArray) {
                    check(written++ < 10) { "broken" }
                    replay.write(bytes)
                }
            }
        }
        val viewModel = viewModel()
        viewModel.start(0, "A", Scenario.FULL)

        val finished = viewModel.finish()
        assertFalse(finished.report.complete)
        assertEquals("internal error (IllegalStateException)", finished.report.stoppedBecause)
        assertTrue(finished.exportReady)
        assertNull(finished.exportError)
        assertEquals(10, TranscriptCodec.decode(exports.saved.getValue("probe-A-full-1.jsonl")).entries.size)
    }

    @Test
    fun `an export that cannot be saved says so`() {
        for (failure in listOf(IOException("no space"), IllegalStateException("broken"))) {
            exports.failure = failure
            val viewModel = viewModel()
            viewModel.start(0, "A", Scenario.STANDBY_CHECK)

            val finished = viewModel.finish()
            assertTrue(finished.report.complete)
            assertFalse(finished.exportReady)
            assertEquals("The export could not be saved", finished.exportError)
            assertNull(viewModel.exportName)
        }
    }

    @Test
    fun `transport that fails to open finishes with a readable reason`() {
        bluetooth.connect = {
            val replay = ReplayTransport(entries, strict = false)
            object : Transport by replay {
                override suspend fun open() = throw IOException("refused")
            }
        }
        val viewModel = viewModel()
        viewModel.start(0, "A", Scenario.FULL)

        val report = viewModel.finish().report
        assertEquals("could not connect to the adapter", report.stoppedBecause)
        assertFalse(report.complete)
    }

    @Test
    fun `a device that is gone finishes with a readable reason`() {
        bluetooth.connect = { throw IllegalStateException("no such device") }
        val viewModel = viewModel()
        viewModel.start(0, "A", Scenario.FULL)

        val report = viewModel.finish().report
        assertEquals("could not connect to the adapter", report.stoppedBecause)
        assertFalse(report.complete)
    }
}
