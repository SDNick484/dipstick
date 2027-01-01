package io.github.sdnick484.dipstick.core.guard

/**
 * The strings that may be written to an adapter. This is written out on its own,
 * without using [Command], so that the two are independent barriers.
 */
object Allowlist {
    private val atWires = setOf(
        "ATZ", "ATD", "ATI", "AT@1", "ATE0", "ATL0", "ATS0", "ATS1", "ATH1", "ATM0",
        "ATAT0", "ATAT1", "ATAT2", "ATDP", "ATDPN", "ATRV", "ATIGN", "ATPC",
    )

    private val patterns = listOf(
        "01[0-9A-F]{2}[1-9]?", // one PID, optionally with a reply count
        "01(?:[0-9A-F]{2}){2,6}", // two to six PIDs
        "02[0-9A-F]{2}00", // freeze frame 00
        "0[69][0-9A-F]{2}",
        "03|07|0A",
        "ATTP[0-9A-C]",
        "ATST(?!00)[0-9A-F]{2}",
    ).map(::Regex)

    fun permits(wire: String): Boolean = wire in atWires || patterns.any { it.matches(wire) }
}
