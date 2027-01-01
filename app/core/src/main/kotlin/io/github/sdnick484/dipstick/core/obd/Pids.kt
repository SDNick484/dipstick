package io.github.sdnick484.dipstick.core.obd

/** One mode 01 PID. [decode] takes exactly [length] data bytes. Formulas are SAE J1979's. */
data class PidSpec(val pid: Int, val name: String, val unit: String, val length: Int, val decode: (List<Int>) -> Double)

private const val MODE_01_REPLY = 0x41

private fun word(raw: List<Int>) = raw[0] * 256 + raw[1]
private fun percent(raw: List<Int>) = raw[0] * 100.0 / 255
private fun trim(raw: List<Int>) = raw[0] * 100.0 / 128 - 100
private fun temperature(raw: List<Int>) = raw[0] - 40.0
private fun byte(raw: List<Int>) = raw[0].toDouble()

object Pids {
    val all: Map<Int, PidSpec> = listOf(
        // The number is the code count; decodeMonitorStatus also reads the MIL.
        PidSpec(0x01, "Monitor status", "codes", 4) { decodeMonitorStatus(it).dtcCount.toDouble() },
        // The first byte is fuel system 1: 2 means closed loop.
        PidSpec(0x03, "Fuel system status", "", 2, ::byte),
        PidSpec(0x04, "Engine load", "%", 1, ::percent),
        PidSpec(0x05, "Coolant temperature", "°C", 1, ::temperature),
        PidSpec(0x06, "Short term fuel trim, bank 1", "%", 1, ::trim),
        PidSpec(0x07, "Long term fuel trim, bank 1", "%", 1, ::trim),
        PidSpec(0x08, "Short term fuel trim, bank 2", "%", 1, ::trim),
        PidSpec(0x09, "Long term fuel trim, bank 2", "%", 1, ::trim),
        PidSpec(0x0B, "Intake manifold pressure", "kPa", 1, ::byte),
        PidSpec(0x0C, "Engine speed", "rpm", 2) { word(it) / 4.0 },
        PidSpec(0x0D, "Vehicle speed", "km/h", 1, ::byte),
        PidSpec(0x0F, "Intake air temperature", "°C", 1, ::temperature),
        PidSpec(0x10, "Mass air flow", "g/s", 2) { word(it) / 100.0 },
        PidSpec(0x11, "Throttle position", "%", 1, ::percent),
        PidSpec(0x1F, "Run time since start", "s", 2) { word(it).toDouble() },
        PidSpec(0x21, "Distance with MIL on", "km", 2) { word(it).toDouble() },
        PidSpec(0x31, "Distance since codes cleared", "km", 2) { word(it).toDouble() },
        PidSpec(0x33, "Barometric pressure", "kPa", 1, ::byte),
        PidSpec(0x42, "Control module voltage", "V", 2) { word(it) / 1000.0 },
        PidSpec(0x46, "Ambient air temperature", "°C", 1, ::temperature),
    ).associateBy { it.pid }

    val fast: List<Int> = listOf(0x0C, 0x0D)
    val slow: List<Int> =
        listOf(0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0B, 0x0F, 0x10, 0x11, 0x03, 0x1F, 0x33, 0x42, 0x46)
    val oncePerTrip: List<Int> = listOf(0x01, 0x21, 0x31)
}

/** The PIDs a support bitmap marks. The top bit of the first byte is PID [base] + 1. */
fun supportedPids(base: Int, data: List<Int>): Set<Int> =
    (0 until data.size * 8)
        .filter { data[it / 8] and (0x80 shr (it % 8)) != 0 }
        .map { base + it + 1 }
        .toSet()

data class PidValue(val ecu: String, val pid: Int, val value: Double, val raw: List<Int>)

/**
 * The values in a mode 01 reply, which may carry several PIDs. Null unless the whole message reads:
 * an unknown PID has an unknown length, so nothing after it can be trusted.
 */
fun decodeMode01(message: EcuMessage): List<PidValue>? {
    val bytes = message.bytes
    if (bytes.firstOrNull() != MODE_01_REPLY) return null

    val values = mutableListOf<PidValue>()
    var index = 1
    while (index < bytes.size) {
        val spec = Pids.all[bytes[index]] ?: return null
        val end = index + 1 + spec.length
        if (end > bytes.size) return null
        val raw = bytes.subList(index + 1, end).toList()
        values += PidValue(message.ecu, spec.pid, spec.decode(raw), raw)
        index = end
    }
    return values.takeIf { it.isNotEmpty() }
}

data class MonitorStatus(val milOn: Boolean, val dtcCount: Int)

/** PID 01: the first byte's top bit is the MIL and the rest is the number of codes. */
fun decodeMonitorStatus(raw: List<Int>): MonitorStatus =
    MonitorStatus(milOn = raw[0] and 0x80 != 0, dtcCount = raw[0] and 0x7F)
