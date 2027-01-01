package io.github.sdnick484.dipstick.core.guard

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.File

/** What a class needs to send bytes past [GuardedTransport]: a write, or the socket or stream to do it with. */
private val directAccess = Regex("""\.write\(|::write\b|[oO]utputStream|BluetoothSocket""")

/** Reads the main sources and fails if anything but [GuardedTransport] writes to a transport. */
class OnlyWriterTest {
    private val projectDir = File(checkNotNull(System.getProperty("dipstick.projectDir")))

    // The Android module may not exist; walking a missing directory yields nothing.
    private val androidSources = kotlinFiles("../android/src/main")
    private val sources = kotlinFiles("src/main") + androidSources

    private fun kotlinFiles(directory: String): List<File> =
        projectDir.resolve(directory).walk().filter { it.isFile && it.extension == "kt" }.toList()

    @Test
    fun `only GuardedTransport calls Transport write`() {
        assertEquals(
            listOf("GuardedTransport.kt"),
            sources.filter { "inner.write(" in it.readText() }.map { it.name },
        )

        val strays = sources
            .filterNot { it.name == "GuardedTransport.kt" || it.name == "BluetoothSppTransport.kt" }
            .filterNot { "/core/transport/" in it.invariantSeparatorsPath }
            .filter { ".write(" in it.readText() }
        assertEquals(emptyList<File>(), strays)
    }

    @Test
    fun `in the Android module only the Bluetooth transport touches the link`() {
        if (androidSources.isEmpty()) return
        assertEquals(
            listOf("BluetoothSppTransport.kt"),
            androidSources.filter { directAccess.containsMatchIn(it.readText()) }.map { it.name },
        )
    }
}
