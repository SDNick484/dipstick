package io.github.sdnick484.dipstick.core.guard

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.File

/** Reads the main sources and fails if anything but [GuardedTransport] writes to a transport. */
class OnlyWriterTest {
    private val projectDir = File(checkNotNull(System.getProperty("dipstick.projectDir")))

    // The Android module may not exist; walking a missing directory yields nothing.
    private val sources = listOf("src/main", "../android/src/main")
        .flatMap { projectDir.resolve(it).walk().filter { file -> file.isFile && file.extension == "kt" } }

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
}
