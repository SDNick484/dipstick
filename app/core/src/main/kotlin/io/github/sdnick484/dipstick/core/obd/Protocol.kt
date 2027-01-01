package io.github.sdnick484.dipstick.core.obd

/** How a reply line is laid out. [LEGACY] is J1850, ISO 9141, and KWP: 3 header bytes and a checksum. */
enum class HeaderKind { CAN_11, CAN_29, LEGACY }

/**
 * The header kind for the adapter's answer to `ATDPN`, or null if it is not one this app reads.
 * A leading `A` only says the protocol was found automatically.
 */
fun headerKindOf(atDpn: String): HeaderKind? = when (atDpn.trim().uppercase().removePrefix("A")) {
    "1", "2", "3", "4", "5" -> HeaderKind.LEGACY
    "6", "8" -> HeaderKind.CAN_11
    "7", "9" -> HeaderKind.CAN_29
    else -> null
}
