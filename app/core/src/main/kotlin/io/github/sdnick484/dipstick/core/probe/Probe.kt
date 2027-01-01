package io.github.sdnick484.dipstick.core.probe

import io.github.sdnick484.dipstick.core.elm.ElmSession
import io.github.sdnick484.dipstick.core.elm.Exchange
import io.github.sdnick484.dipstick.core.elm.Reply
import io.github.sdnick484.dipstick.core.elm.kind
import io.github.sdnick484.dipstick.core.guard.At
import io.github.sdnick484.dipstick.core.guard.AtTryProtocol
import io.github.sdnick484.dipstick.core.guard.Command
import io.github.sdnick484.dipstick.core.guard.Mode01
import io.github.sdnick484.dipstick.core.guard.Mode02
import io.github.sdnick484.dipstick.core.guard.Mode03
import io.github.sdnick484.dipstick.core.guard.Mode06
import io.github.sdnick484.dipstick.core.guard.Mode07
import io.github.sdnick484.dipstick.core.guard.Mode09
import io.github.sdnick484.dipstick.core.guard.Mode0A
import io.github.sdnick484.dipstick.core.obd.EcuMessage
import io.github.sdnick484.dipstick.core.obd.HeaderKind
import io.github.sdnick484.dipstick.core.obd.Parsed
import io.github.sdnick484.dipstick.core.obd.PidValue
import io.github.sdnick484.dipstick.core.obd.Pids
import io.github.sdnick484.dipstick.core.obd.decodeDtcs
import io.github.sdnick484.dipstick.core.obd.decodeMode01
import io.github.sdnick484.dipstick.core.obd.decodeVin
import io.github.sdnick484.dipstick.core.obd.headerKindOf
import io.github.sdnick484.dipstick.core.obd.parseData
import io.github.sdnick484.dipstick.core.obd.supportedPids
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

enum class Scenario { FULL, START_CAPTURE, SHUTDOWN_CAPTURE, STANDBY_CHECK }

/**
 * [searchTimeoutMs] is for an automatic search, which tries every protocol. [protocolTryTimeoutMs] is for
 * each single protocol, when an adapter cannot search.
 */
data class ProbeLimits(
    val resetTimeoutMs: Long = 3_000,
    val commandTimeoutMs: Long = 5_000,
    val searchTimeoutMs: Long = 30_000,
    val protocolTryTimeoutMs: Long = 12_000,
    val voltageReads: Int = 20,
    val rateRequests: Int = 30,
    val cycleMs: Long = 20_000,
    val startCaptureMs: Long = 90_000,
    val shutdownCaptureMs: Long = 180_000,
    val maxCaptureMs: Long = 900_000,
)

private const val NO_CONNECTION = "could not connect to the adapter"
private const val NO_ADAPTER = "no adapter answered"
private const val NO_ECU = "no ECU answered (ignition off?)"
private const val LINK_LOST = "link lost"
private const val STOPPED = "stopped by user"
private const val CAPTURE_LIMIT = "capture limit reached"

/** The most adapter text that goes in the report. */
private const val MAX_TEXT = 40

/** Likeliest first: CAN at 500 kbaud, CAN at 250 kbaud, J1850, then ISO 9141 and KWP. */
private const val FALLBACK_PROTOCOLS = "678921345"

/** What [ProbeReport.modes] says of a command that every ECU that answered refused. */
private const val NEGATIVE = "negative"
private const val NEGATIVE_REPLY = 0x7F

private const val MODE_01_REPLY = 0x41
private const val BITMAP_BYTES = 4
private const val PIDS_PER_BITMAP = 0x20
private const val LAST_BITMAP = 0xC0
private const val FREEZE_FRAME_DTC = 0x02
private const val MAX_MULTI_PIDS = 6

private val engineSpeed = Mode01(listOf(0x0C))
private val protocolNumber = Regex("A?([0-9A-C])")
private val voltage = Regex("(\\d{1,2}(?:\\.\\d+)?) ?V?", RegexOption.IGNORE_CASE)

/** Ends a run early. What was gathered is already in the report. */
private class RunEnded(val reason: String) : Exception()

/**
 * Runs one scripted sequence of read requests and reports what came back. Use a new one for each
 * run. [progress] gets fixed step names, never anything the adapter or the car said.
 */
class Probe(
    private val session: ElmSession,
    private val clock: () -> Long,
    private val stopRequested: () -> Boolean = { false },
    private val progress: (String) -> Unit = {},
) {
    private val report = ReportBuilder()

    /** The user stops a capture after seeing enough, so a stop from here on does not make it incomplete. */
    private var capturing = false

    /** How the car's replies are laid out, for `Redactor.export`. Null until the protocol is known. */
    val headerKind: HeaderKind? get() = report.headerKind

    /** Throws nothing but a cancellation, and always closes the session. */
    suspend fun run(scenario: Scenario, limits: ProbeLimits = ProbeLimits()): ProbeReport {
        try {
            Run(limits).perform(scenario)
        } catch (end: RunEnded) {
            report.stoppedBecause = end.reason
            report.complete = end.reason == STOPPED && capturing
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Its message could hold anything, so only its type is reported.
            report.stoppedBecause = "internal error (${e::class.simpleName ?: "unnamed"})"
            report.complete = false
        } finally {
            session.close()
        }
        return report.build(scenario)
    }

    /** The steps. Each adds what it finds to [report], and throws [RunEnded] if the run cannot go on. */
    private inner class Run(private val limits: ProbeLimits) {
        suspend fun perform(scenario: Scenario) {
            connect()
            setUpAdapter()
            when (scenario) {
                Scenario.FULL -> probeEverything()
                Scenario.START_CAPTURE -> captureStart()
                Scenario.SHUTDOWN_CAPTURE -> captureShutdown()
                Scenario.STANDBY_CHECK -> readVoltage { it < 1 }
            }
        }

        private suspend fun connect() {
            progress("Connecting")
            try {
                session.open()
            } catch (_: IOException) {
                throw RunEnded(NO_CONNECTION)
            }
            session.settle()
        }

        /** An adapter that misses the reset gets one more chance, with `ATI`, before the run gives up. */
        private suspend fun setUpAdapter() {
            progress("Setting up the adapter")
            val reset = firstContact(At.RESET, limits.resetTimeoutMs)
            report.startedAtMs = reset.sentAtMs
            val earlyIdentity = if (reset.reply.isSilence()) firstContact(At.IDENTIFY) else null
            if (earlyIdentity?.reply?.isSilence() == true) throw RunEnded(NO_ADAPTER)
            // That may have been the late answer to the reset, with the one to ATI still to come.
            if (earlyIdentity != null) session.settle()

            for (command in listOf(At.ECHO_OFF, At.LINEFEEDS_OFF, At.HEADERS_ON, At.MEMORY_OFF)) {
                ask(command, record = ::addToSetup)
            }
            val identity = earlyIdentity ?: ask(At.IDENTIFY, record = ::addToSetup)
            report.identity = textOf(identity.reply, skip = At.RESET.wire)
            report.description = textOf(ask(At.DEVICE_DESCRIPTION, record = ::addToSetup).reply)
        }

        /** Like [ask], but silence or a dead link is for the caller to judge. */
        private suspend fun firstContact(command: At, timeoutMs: Long = limits.commandTimeoutMs): Exchange {
            endIfStopped()
            return exchange(command, timeoutMs).also(::addToSetup)
        }

        private fun addToSetup(exchange: Exchange) {
            report.setup[exchange.wire] = exchange.reply.kind
        }

        private suspend fun probeEverything() {
            readVoltage { it < limits.voltageReads }
            findProtocol()
            discoverPids()
            readModes()
            readValues()
            measureRates()
            readVin() // Last: the export drops every reply after it.
        }

        /** Nothing but `ATRV`, so that the car sees no traffic while it cranks. */
        private suspend fun captureStart() {
            beginCapture()
            val endsAt = clock() + limits.startCaptureMs
            readVoltage(::addToTimeline) { clock() < endsAt }
        }

        /** A stop that was asked for before this still ends the run as incomplete. */
        private fun beginCapture() {
            endIfStopped()
            capturing = true
        }

        /** Watches until the engine has been silent for long enough, and never past the capture limit. */
        private suspend fun captureShutdown() {
            findProtocol()
            beginCapture()
            progress("Waiting for the engine to stop")
            val limitAt = clock() + limits.maxCaptureMs
            var silenceEndsAt = Long.MAX_VALUE
            val commands = generateSequence { listOf(engineSpeed, At.READ_VOLTAGE) }.flatten()
            for (command in commands.takeWhile { clock() < minOf(silenceEndsAt, limitAt) }) {
                val exchange = ask(command, record = ::addToTimeline)
                if (command != engineSpeed) continue
                if (exchange.reply is Reply.Data) {
                    silenceEndsAt = Long.MAX_VALUE // One missed reply is not a stopped engine.
                } else if (silenceEndsAt == Long.MAX_VALUE) {
                    silenceEndsAt = exchange.endedAtMs + limits.shutdownCaptureMs
                }
            }
            if (clock() < silenceEndsAt) throw RunEnded(CAPTURE_LIMIT)
        }

        /** Reads for as long as [another] allows, given how many requests have been sent. */
        private suspend fun readVoltage(record: (Exchange) -> Unit = {}, another: (Int) -> Boolean) {
            progress("Reading the battery voltage")
            val volts = mutableListOf<Double>()
            val startedAt = clock()
            var sent = 0
            try {
                while (another(sent)) {
                    sent++
                    voltsIn(ask(At.READ_VOLTAGE, record = record).reply)?.let(volts::add)
                }
            } finally {
                report.voltage = voltageStats(volts, clock() - startedAt)
            }
        }

        private suspend fun findProtocol() {
            progress("Finding the protocol")
            val automatic = ask(AtTryProtocol('0')).reply != Reply.Unknown
            val startedAt = clock()
            var failed: Exchange? = null
            val timeoutMs = if (automatic) limits.searchTimeoutMs else limits.protocolTryTimeoutMs
            for (protocol in if (automatic) "0" else FALLBACK_PROTOCOLS) {
                if (!automatic) ask(AtTryProtocol(protocol))
                val search = ask(Mode01(listOf(0x00)), timeoutMs)
                if (search.reply is Reply.Data) {
                    return describeProtocol(protocol, search.endedAtMs - startedAt)
                }
                failed = search
            }
            report.searchFailedAfterMs = failed?.let { it.endedAtMs - startedAt }
            report.searchFailedKind = failed?.reply?.kind
            throw RunEnded(NO_ECU)
        }

        /** [tried] stands in if the adapter does not say which protocol it is using. */
        private suspend fun describeProtocol(tried: Char, searchMs: Long) {
            val answer = textOf(ask(At.DESCRIBE_PROTOCOL_NUMBER).reply).orEmpty().uppercase()
            val number = protocolNumber.matchEntire(answer)?.groupValues?.get(1) ?: tried.toString()
            report.headerKind = headerKindOf(number)
            report.protocol = ProtocolInfo(
                number = number,
                description = textOf(ask(At.DESCRIBE_PROTOCOL).reply).orEmpty(),
                headerKind = report.headerKind?.name ?: "unknown",
                searchMs = searchMs,
            )
        }

        private suspend fun discoverPids() {
            progress("Finding the supported PIDs")
            for (base in 0x00..LAST_BITMAP step PIDS_PER_BITMAP) {
                // The last bit of each bitmap says whether the next one exists.
                if (base > 0 && !report.supports(base)) return
                for (message in messagesIn(ask(Mode01(listOf(base))).reply)) {
                    val bitmap = message.bytes.drop(2)
                    if (message.bytes.take(2) != listOf(MODE_01_REPLY, base) || bitmap.size < BITMAP_BYTES) continue
                    report.supported.merge(message.ecu, supportedPids(base, bitmap.take(BITMAP_BYTES)), Set<Int>::plus)
                }
            }
        }

        private suspend fun readModes() {
            progress("Trying the other modes")
            askMode(Mode09(0x00))
            readTroubleCodes("stored", Mode03, replyByte = 0x43)
            readTroubleCodes("pending", Mode07, replyByte = 0x47)
            readTroubleCodes("permanent", Mode0A, replyByte = 0x4A)
            askMode(Mode06(0x00))
            askMode(Mode02(FREEZE_FRAME_DTC))
        }

        private suspend fun askMode(command: Command): Reply =
            ask(command) { report.modes[it.wire] = modeKind(it.reply) }.reply

        private fun modeKind(reply: Reply): String {
            val messages = messagesIn(reply)
            val refused = messages.isNotEmpty() && messages.all { it.bytes.first() == NEGATIVE_REPLY }
            return if (refused) NEGATIVE else reply.kind
        }

        private suspend fun readTroubleCodes(name: String, command: Command, replyByte: Int) {
            val messages = messagesIn(askMode(command)).filter { it.bytes.first() == replyByte }
            val kind = report.headerKind ?: return
            // A legacy ECU sends as many messages as its codes need.
            val codes = messages.groupBy { it.ecu }.flatMap { (ecu, parts) ->
                parts.mapNotNull { decodeDtcs(it, kind) }.map { part -> part.map { "$ecu:$it" } }
            }
            if (codes.isNotEmpty()) report.dtcs[name] = codes.flatten()
        }

        private suspend fun readValues() {
            progress("Reading values")
            for (pid in (Pids.fast + Pids.slow + Pids.oncePerTrip).filter(report::supports)) {
                val spec = Pids.all.getValue(pid)
                valuesIn(ask(Mode01(listOf(pid))).reply, listOf(pid)).mapTo(report.values) {
                    ReadValue(it.ecu, pid, spec.name, it.value.rounded(), spec.unit)
                }
            }
        }

        private suspend fun measureRates() {
            val single = repeated(engineSpeed)
            measure("single", single)
            measure("single-count", repeated(Mode01(engineSpeed.pids, expectedReplies = 1)))
            measureWith(At.TIMING_AUTO2, restore = At.TIMING_AUTO1, "timing-auto2", single)
            measureWith(At.SPACES_OFF, restore = At.SPACES_ON, "spaces-off", single)
            measureMulti()
            measureCycle()
        }

        private fun repeated(request: Mode01): Sequence<Mode01> =
            generateSequence(request) { it }.take(limits.rateRequests)

        /** Only CAN carries more than one PID per request. */
        private suspend fun measureMulti() {
            if (report.headerKind != HeaderKind.CAN_11 && report.headerKind != HeaderKind.CAN_29) return
            measure("multi-2", repeated(Mode01(listOf(0x0C, 0x0D))))
            val pids = (Pids.fast + Pids.slow).filter(report::supports).take(MAX_MULTI_PIDS)
            if (pids.size >= 2) measure("multi-6", repeated(Mode01(pids)))
        }

        /** The polling pattern trip logging would use. */
        private suspend fun measureCycle() {
            val fast = Pids.fast.filter(report::supports)
            val slow = Pids.slow.filter(report::supports)
            if (fast.isEmpty() && slow.isEmpty()) return
            val endsAt = clock() + limits.cycleMs
            measure("cycle", pollingCycle(fast, slow).takeWhile { clock() < endsAt })
        }

        /** Sends [requests] back to back, and gives up if the first three all fail. */
        private suspend fun measure(name: String, requests: Sequence<Mode01>) {
            progress("Measuring rates: $name")
            val tally = RateTally(name)
            val startedAt = clock()
            try {
                for (request in requests) {
                    ask(request) { tally.add(it, valuesIn(it.reply, request.pids).size) }
                    if (tally.hopeless) break
                }
            } finally {
                if (tally.requests > 0) report.rates += tally.result(clock() - startedAt)
            }
        }

        /** As [measure], with [setting] in force. It is undone however the experiment ends. */
        private suspend fun measureWith(setting: At, restore: At, name: String, requests: Sequence<Mode01>) {
            val known = ask(setting).reply != Reply.Unknown
            val ended = try {
                // Without the setting, the numbers would only be those of "single" again.
                if (known) measure(name, requests) else report.rates += RateTally(name).result(wallMs = 0)
                null
            } catch (end: RunEnded) {
                end
            }
            if (ended?.reason != LINK_LOST) transact(restore)
            if (ended != null) throw ended
        }

        /** The reset stops an adapter that is still sending the VIN, so it goes out even after a stop request. */
        private suspend fun readVin() {
            progress("Checking that the VIN can be read")
            report.vinRead = decodeVin(messagesIn(askMode(Mode09(0x02)))) != null
            transact(At.RESET, limits.resetTimeoutMs)
        }

        /** Sends one command of the script, unless the user has asked to stop. */
        private suspend fun ask(
            command: Command,
            timeoutMs: Long = limits.commandTimeoutMs,
            record: (Exchange) -> Unit = {},
        ): Exchange {
            endIfStopped()
            return transact(command, timeoutMs, record)
        }

        /** [record] sees the exchange even if it ends the run. */
        private suspend fun transact(
            command: Command,
            timeoutMs: Long = limits.commandTimeoutMs,
            record: (Exchange) -> Unit = {},
        ): Exchange {
            val exchange = exchange(command, timeoutMs)
            record(exchange)
            if (exchange.reply == Reply.Disconnected) throw RunEnded(LINK_LOST)
            return exchange
        }

        /** After a timeout the answer may still come, and the next command would get it as its own. */
        private suspend fun exchange(command: Command, timeoutMs: Long): Exchange {
            val exchange = session.exchange(command, timeoutMs)
            if (exchange.reply is Reply.Timeout) session.settle()
            return exchange
        }

        private fun endIfStopped() {
            if (stopRequested()) throw RunEnded(STOPPED)
        }

        private fun addToTimeline(exchange: Exchange) {
            val value = voltsIn(exchange.reply) ?: valuesIn(exchange.reply, engineSpeed.pids).firstOrNull()?.value
            report.timeline += TimelinePoint(
                t = exchange.sentAtMs - report.startedAtMs,
                wire = exchange.wire,
                kind = exchange.reply.kind,
                value = value?.rounded(),
            )
        }

        /** Empty if the reply is not data, or cannot be read. */
        private fun messagesIn(reply: Reply): List<EcuMessage> {
            val kind = report.headerKind ?: return emptyList()
            val lines = (reply as? Reply.Data)?.lines ?: return emptyList()
            return (parseData(lines, kind) as? Parsed.Messages)?.messages.orEmpty()
        }

        /** The values of [pids] in a mode 01 reply. Any other PID is not an answer to this request. */
        private fun valuesIn(reply: Reply, pids: List<Int>): List<PidValue> =
            messagesIn(reply).flatMap { decodeMode01(it).orEmpty() }.filter { it.pid in pids }
    }
}

/** The fast PIDs, then the next slow one in turn, without end. */
private fun pollingCycle(fast: List<Int>, slow: List<Int>): Sequence<Mode01> = sequence {
    var turn = 0
    while (true) {
        yieldAll(fast)
        if (slow.isNotEmpty()) yield(slow[turn++ % slow.size])
    }
}.map { Mode01(listOf(it)) }

private val Exchange.endedAtMs: Long get() = sentAtMs + elapsedMs

private fun Reply.isSilence(): Boolean = this is Reply.Timeout || this == Reply.Disconnected

/** The first line of an adapter's own text, cut short. [skip] is an earlier command that may be echoed first. */
private fun textOf(reply: Reply, skip: String? = null): String? =
    (reply as? Reply.Text)?.lines?.firstOrNull { it != skip }?.take(MAX_TEXT)

private fun voltsIn(reply: Reply): Double? =
    textOf(reply)?.let(voltage::matchEntire)?.groupValues?.get(1)?.toDouble()
