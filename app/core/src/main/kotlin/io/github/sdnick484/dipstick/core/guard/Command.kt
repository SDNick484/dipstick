package io.github.sdnick484.dipstick.core.guard

/**
 * Everything the app can ask an adapter or a car to do. Every command reads;
 * there is no way to build one that clears, writes, or actuates.
 */
sealed interface Command {
    /** The text sent to the adapter, without the terminating carriage return. */
    val wire: String
}

/**
 * Adapter setup and query commands, and only those a scenario sends. `ATSP`,
 * `ATSH`, `ATPP`, and `ATMA` must never join them: they save to adapter memory,
 * address arbitrary modules, or flood the link.
 */
enum class At(override val wire: String) : Command {
    RESET("ATZ"), // start from a known state and read the version banner
    IDENTIFY("ATI"), // the version the adapter claims to be
    DEVICE_DESCRIPTION("AT@1"), // the maker's description, which helps tell clones apart
    ECHO_OFF("ATE0"), // replies without the command repeated
    LINEFEEDS_OFF("ATL0"), // lines end in a carriage return only
    SPACES_OFF("ATS0"), // shorter replies, for a higher sample rate
    SPACES_ON("ATS1"), // readable replies, and a fallback if ATS0 is not honoured
    HEADERS_ON("ATH1"), // shows which module answered
    MEMORY_OFF("ATM0"), // do not save the last protocol in the adapter
    TIMING_AUTO1("ATAT1"), // adaptive timing, to measure request rates
    TIMING_AUTO2("ATAT2"), // aggressive adaptive timing, to measure request rates
    DESCRIBE_PROTOCOL("ATDP"), // protocol name for the report
    DESCRIBE_PROTOCOL_NUMBER("ATDPN"), // protocol number, which decides how frames are parsed
    READ_VOLTAGE("ATRV"), // battery voltage, available even with the engine off
}

/**
 * Tries only [protocol], where `0` means an automatic search. The choice stays out of the adapter's
 * memory only while memory is off (`ATM0`).
 */
data class AtTryProtocol(val protocol: Char) : Command {
    init {
        require(protocol in '0'..'9') { "protocol must be 0-9" }
    }

    override val wire: String = "ATTP$protocol"
}

/** Current data: one to six PIDs, and for a single PID an optional reply count. */
data class Mode01(val pids: List<Int>, val expectedReplies: Int? = null) : Command {
    init {
        require(pids.size in 1..6) { "one to six PIDs" }
        require(pids.all { it in 0..255 }) { "PID must be 0..255" }
        require(expectedReplies == null || pids.size == 1) { "a reply count needs exactly one PID" }
        require(expectedReplies == null || expectedReplies in 1..9) { "reply count must be 1..9" }
    }

    override val wire: String =
        "01" + pids.joinToString("") { hexByte(it) } + (expectedReplies?.toString() ?: "")
}

/** Freeze frame data, always from frame 00. */
data class Mode02(val pid: Int) : Command {
    init {
        require(pid in 0..255) { "PID must be 0..255" }
    }

    override val wire: String = "02" + hexByte(pid) + "00"
}

/** Stored trouble codes. */
data object Mode03 : Command {
    override val wire: String = "03"
}

/** On-board monitoring test results. */
data class Mode06(val mid: Int) : Command {
    init {
        require(mid in 0..255) { "MID must be 0..255" }
    }

    override val wire: String = "06" + hexByte(mid)
}

/** Pending trouble codes. */
data object Mode07 : Command {
    override val wire: String = "07"
}

/** Vehicle information. */
data class Mode09(val infoType: Int) : Command {
    init {
        require(infoType in 0..255) { "info type must be 0..255" }
    }

    override val wire: String = "09" + hexByte(infoType)
}

/** Permanent trouble codes. */
data object Mode0A : Command {
    override val wire: String = "0A"
}

private fun hexByte(value: Int): String = value.toString(16).uppercase().padStart(2, '0')
