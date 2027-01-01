package io.github.sdnick484.dipstick.core.probe

import io.github.sdnick484.dipstick.core.elm.Exchange
import io.github.sdnick484.dipstick.core.elm.Reply
import io.github.sdnick484.dipstick.core.elm.kind
import io.github.sdnick484.dipstick.core.obd.HeaderKind
import kotlin.math.ceil
import kotlin.math.roundToLong
import kotlinx.serialization.Serializable

/** What `ATI` and `AT@1` answered. */
@Serializable
data class AdapterInfo(val identity: String, val description: String?)

/** [reads] counts the `ATRV` replies that held a voltage. */
@Serializable
data class VoltageStats(val reads: Int, val min: Double, val max: Double, val perSecond: Double)

/** [headerKind] is the name of a [HeaderKind], or "unknown" for a protocol this app does not read. */
@Serializable
data class ProtocolInfo(val number: String, val description: String, val headerKind: String, val searchMs: Long)

@Serializable
data class EcuInfo(val ecu: String, val supported: List<Int>)

@Serializable
data class ReadValue(val ecu: String, val pid: Int, val name: String, val value: Double, val unit: String)

/**
 * One rate experiment. [failures] counts the requests that gave no value, by reply kind, with
 * "undecoded" for data that did not hold what was asked. The times are of the successful requests.
 */
@Serializable
data class RateResult(
    val name: String,
    val supported: Boolean,
    val requests: Int,
    val ok: Int,
    val failures: Map<String, Int>,
    val medianMs: Long,
    val p95Ms: Long,
    val requestsPerSecond: Double,
    val valuesPerSecond: Double,
)

/** One exchange of a capture. [t] is on the transcript's clock. */
@Serializable
data class TimelinePoint(val t: Long, val wire: String, val kind: String, val value: Double?)

/**
 * What one run found out. It never holds the VIN, or any reply text beyond the short descriptions
 * in [adapter] and [protocol]. A capture that the user stopped is [complete], with [stoppedBecause]
 * set. [setup] maps each setup command that was sent to its reply kind. [searchFailedKind] is the
 * reply kind of the last `0100` of a search that found no ECU. [modes] maps a command to its reply
 * kind, or to "negative" if the ECUs answered only to refuse it, and [dtcs] has a key only for the
 * trouble code requests that were answered.
 */
@Serializable
data class ProbeReport(
    val scenario: String,
    val complete: Boolean,
    val stoppedBecause: String?,
    val adapter: AdapterInfo?,
    val setup: Map<String, String>,
    val voltage: VoltageStats?,
    val protocol: ProtocolInfo?,
    val searchFailedAfterMs: Long?,
    val searchFailedKind: String?,
    val ecus: List<EcuInfo>,
    val modes: Map<String, String>,
    val dtcs: Map<String, List<String>>,
    val vinRead: Boolean,
    val values: List<ReadValue>,
    val rates: List<RateResult>,
    val timeline: List<TimelinePoint>,
)

/** Collects a run's findings as they come, so that a run cut short keeps what it has. */
internal class ReportBuilder {
    var startedAtMs = 0L
    var headerKind: HeaderKind? = null

    var complete = true

    /** Null while nothing has ended the run early. */
    var stoppedBecause: String? = null
    var identity: String? = null
    var description: String? = null
    val setup = linkedMapOf<String, String>()
    var voltage: VoltageStats? = null
    var protocol: ProtocolInfo? = null
    var searchFailedAfterMs: Long? = null
    var searchFailedKind: String? = null
    val supported = linkedMapOf<String, Set<Int>>()
    val modes = linkedMapOf<String, String>()
    val dtcs = linkedMapOf<String, List<String>>()
    var vinRead = false
    val values = mutableListOf<ReadValue>()
    val rates = mutableListOf<RateResult>()
    val timeline = mutableListOf<TimelinePoint>()

    /** Whether any ECU supports [pid]. */
    fun supports(pid: Int): Boolean = supported.values.any { pid in it }

    fun build(scenario: Scenario) = ProbeReport(
        scenario = scenario.name.lowercase(),
        complete = complete,
        stoppedBecause = stoppedBecause,
        adapter = identity?.let { AdapterInfo(it, description) },
        setup = setup.toMap(),
        voltage = voltage,
        protocol = protocol,
        searchFailedAfterMs = searchFailedAfterMs,
        searchFailedKind = searchFailedKind,
        ecus = supported.map { (ecu, pids) -> EcuInfo(ecu, pids.sorted()) },
        modes = modes.toMap(),
        dtcs = dtcs.toMap(),
        vinRead = vinRead,
        values = values.toList(),
        rates = rates.toList(),
        timeline = timeline.toList(),
    )
}

/** Counts one experiment's requests. */
internal class RateTally(private val name: String) {
    private val okMs = mutableListOf<Long>()
    private val failures = linkedMapOf<String, Int>()
    private var values = 0

    var requests = 0
        private set

    /** The first three requests all failed. */
    val hopeless: Boolean get() = requests == 3 && okMs.isEmpty()

    fun add(exchange: Exchange, decodedValues: Int) {
        requests++
        values += decodedValues
        if (decodedValues > 0) {
            okMs += exchange.elapsedMs
        } else {
            val why = if (exchange.reply is Reply.Data) "undecoded" else exchange.reply.kind
            failures.merge(why, 1, Int::plus)
        }
    }

    fun result(wallMs: Long): RateResult {
        val sorted = okMs.sorted()
        return RateResult(
            name = name,
            supported = okMs.isNotEmpty(),
            requests = requests,
            ok = okMs.size,
            failures = failures.toMap(),
            medianMs = percentile(sorted, 0.5),
            p95Ms = percentile(sorted, 0.95),
            requestsPerSecond = perSecond(requests, wallMs),
            valuesPerSecond = perSecond(values, wallMs),
        )
    }
}

internal fun voltageStats(volts: List<Double>, wallMs: Long): VoltageStats? {
    if (volts.isEmpty()) return null
    return VoltageStats(volts.size, volts.min().rounded(), volts.max().rounded(), perSecond(volts.size, wallMs))
}

/**
 * To three decimals. Every number in the report goes through this: the digits of an unrounded one
 * can look like a VIN, and the export would be refused.
 */
internal fun Double.rounded(): Double = (this * 1000).roundToLong() / 1000.0

/** The nearest-rank percentile of an ascending list, or 0 if it is empty. */
private fun percentile(sorted: List<Long>, fraction: Double): Long =
    sorted.getOrElse(ceil(sorted.size * fraction).toInt() - 1) { 0 }

private fun perSecond(count: Int, wallMs: Long): Double =
    if (wallMs <= 0) 0.0 else (count * 1000.0 / wallMs).rounded()
