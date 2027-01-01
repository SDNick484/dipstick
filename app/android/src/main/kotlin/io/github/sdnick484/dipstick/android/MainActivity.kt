package io.github.sdnick484.dipstick.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.sdnick484.dipstick.core.probe.ProbeReport
import io.github.sdnick484.dipstick.core.probe.Scenario

private val slots = listOf("A", "B", "C")

private val Scenario.label: String
    get() = when (this) {
        Scenario.FULL -> "Full probe"
        Scenario.START_CAPTURE -> "Start capture"
        Scenario.SHUTDOWN_CAPTURE -> "Shutdown capture"
        Scenario.STANDBY_CHECK -> "Standby check"
    }

class MainActivity : ComponentActivity() {
    private val exports by lazy {
        val app = applicationContext // The view model keeps this, and outlives the activity.
        FileExportStore { app.getExternalFilesDir("exports") }
    }
    private val viewModel: ProbeViewModel by viewModels {
        viewModelFactory { initializer { ProbeViewModel(AndroidBluetoothGateway(applicationContext), exports) } }
    }
    private val permissionRequest = registerForActivityResult(RequestPermission()) { viewModel.recheck() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            Theme {
                val state by viewModel.state.collectAsStateWithLifecycle()
                ProbeScreen(state, viewModel::start, viewModel::stop, ::share, viewModel::refresh)
            }
        }
        if (savedInstanceState == null && !AndroidBluetoothGateway.isAllowed(this)) {
            permissionRequest.launch(AndroidBluetoothGateway.PERMISSION)
        }
    }

    /** Bluetooth or the permission may have changed while the user was in Settings. */
    override fun onResume() {
        super.onResume()
        viewModel.recheck()
    }

    private fun share() {
        val name = viewModel.exportName ?: return
        val uri = FileProvider.getUriForFile(this, "$packageName.exports", exports.file(name))
        val send = Intent(Intent.ACTION_SEND)
            .setType("application/x-ndjson")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, null))
    }
}

@Composable
private fun Theme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val colors = if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    MaterialTheme(colors) { Surface(Modifier.fillMaxSize(), content = content) }
}

@Composable
private fun ProbeScreen(
    state: ScreenState,
    onStart: (deviceId: Int, slot: String, scenario: Scenario) -> Unit,
    onStop: () -> Unit,
    onShare: () -> Unit,
    onRefresh: () -> Unit,
) {
    // Kept here so that the next run in the same car starts with the same choices.
    var device by remember { mutableStateOf<PairedDevice?>(null) }
    var slot by rememberSaveable { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .verticalScroll(rememberScrollState())
            .safeDrawingPadding()
            .padding(16.dp)
            .fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Dipstick", style = MaterialTheme.typography.headlineMedium)
        when (state) {
            is ScreenState.Blocked -> {
                Text(state.reason)
                // Turning Bluetooth on from Quick Settings does not pause the activity, so nothing else looks.
                Button(onRefresh) { Text("Check again") }
            }
            is ScreenState.Ready -> {
                DeviceList(state.devices, device) { device = it }
                SlotPicker(slot) { slot = it }
                ScenarioButtons(device?.takeIf { it in state.devices }, slot, onStart)
            }
            is ScreenState.Running -> Progress(state, onStop)
            is ScreenState.Finished -> {
                if (state.exportReady) Button(onShare) { Text("Share") }
                state.exportError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                OutlinedButton(onRefresh) { Text("New run") }
                Report(state.report)
            }
        }
    }
}

@Composable
private fun Heading(text: String) = Text(text, style = MaterialTheme.typography.titleMedium)

@Composable
private fun DeviceList(devices: List<PairedDevice>, selected: PairedDevice?, onSelect: (PairedDevice) -> Unit) {
    Heading("Adapter")
    for (device in devices) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectable(device == selected, role = Role.RadioButton) { onSelect(device) }
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = device == selected, onClick = null)
            Text(device.name)
        }
    }
}

@Composable
private fun SlotPicker(selected: String?, onSelect: (String) -> Unit) {
    Heading("Car")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (slot in slots) {
            FilterChip(slot == selected, { onSelect(slot) }, { Text("Car $slot") })
        }
    }
}

/** They stay disabled until an adapter and a car are picked. */
@Composable
private fun ScenarioButtons(device: PairedDevice?, slot: String?, onStart: (Int, String, Scenario) -> Unit) {
    Heading("Scenario")
    for (scenario in Scenario.entries) {
        Button(
            onClick = { if (device != null && slot != null) onStart(device.id, slot, scenario) },
            modifier = Modifier.fillMaxWidth(),
            enabled = device != null && slot != null,
        ) { Text(scenario.label) }
    }
}

@Composable
private fun Progress(state: ScreenState.Running, onStop: () -> Unit) {
    // A stop waits for the command, or the connection, that is under way.
    var stopping by remember { mutableStateOf(false) }

    Heading(state.scenario.label)
    LinearProgressIndicator(Modifier.fillMaxWidth().keepScreenOn())
    Text("${state.progress} (${state.exchanges} exchanges)")
    Button(
        onClick = {
            stopping = true
            onStop()
        },
        enabled = !stopping,
    ) { Text(if (stopping) "Stopping" else "Stop") }
}

@Composable
private fun Report(report: ProbeReport) {
    Heading(if (report.complete) "Complete" else "Incomplete")
    report.stoppedBecause?.let { Text("Ended because: $it") }

    Heading("Adapter")
    Text(report.adapter?.run { listOfNotNull(identity, description).joinToString(", ") } ?: "Not identified")
    report.setup["ATM0"]?.takeIf { it != "text" }?.let { Text("ATM0 was not confirmed: $it") }
    report.voltage?.run { Text("$min to $max V, $reads reads, $perSecond per second") }

    Heading("Protocol")
    Text(report.protocol?.run { "$number, $description, $headerKind, found in $searchMs ms" } ?: "Not found")
    report.searchFailedAfterMs?.let { Text("The search failed after $it ms") }

    Section("ECUs", report.ecus) { "${it.ecu}: ${it.supported.size} PIDs" }
    Section("Modes", report.modes.entries) { "${it.key}: ${it.value}" }
    Section("Values", report.values) { "${it.ecu} ${it.name}: ${it.value} ${it.unit}" }
    Section("Rates", report.rates) {
        if (it.supported) {
            "${it.name}: ${it.requestsPerSecond} requests and ${it.valuesPerSecond} values per second, " +
                "median ${it.medianMs} ms, p95 ${it.p95Ms} ms, ${it.ok} of ${it.requests} ok"
        } else {
            "${it.name}: not supported"
        }
    }
    if (report.timeline.isNotEmpty()) Text("Timeline: ${report.timeline.size} points")
}

@Composable
private fun <T> Section(title: String, items: Collection<T>, line: (T) -> String) {
    if (items.isEmpty()) return
    Heading(title)
    for (item in items) Text(line(item), style = MaterialTheme.typography.bodyMedium)
}
