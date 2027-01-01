package io.github.sdnick484.dipstick.core.transcript

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Guards the committed transcripts: the repository is public. */
class FixtureVinTest {
    private val fixtures = File(checkNotNull(System.getProperty("dipstick.projectDir")))
        .resolve("src/test/resources/transcripts")
        .walk()
        .filter { it.isFile && it.extension == "jsonl" }
        .toList()

    @Test
    fun `no committed transcript holds a VIN`() {
        assertTrue(fixtures.isNotEmpty(), "no transcripts found")
        for (file in fixtures) {
            val entries = TranscriptCodec.decode(file.readText()).entries
            assertTrue(setOf(FAKE_VIN).containsAll(Redactor.findVins(entries)), "a VIN in ${file.name}")
            assertEquals(emptyList<Int>(), Redactor.findVinFragments(entries), "a VIN fragment in ${file.name}")
            entries.filter { it.tx.startsWith("09") && it.tx != "0900" && it.tx != "0902" }
                .forEach { assertEquals(REDACTED, it.rx, "${file.name}: ${it.tx}") }
        }
    }

    @Test
    fun `no committed transcript holds a wall-clock time or a device name`() {
        assertTrue(fixtures.isNotEmpty(), "no transcripts found")
        for (file in fixtures) {
            val lines = file.readText().lines().filter { it.isNotBlank() }
                .map { Json.parseToJsonElement(it).jsonObject }
            assertEquals(setOf("v", "kind", "slot", "scenario", "app"), lines.first().keys, file.name)
            val entries = lines.drop(1).let { if (it.lastOrNull()?.keys == setOf("report")) it.dropLast(1) else it }
            entries.forEach { assertEquals(setOf("t", "tx", "rx", "end"), it.keys, file.name) }
            assertEquals(0L, entries.first().getValue("t").jsonPrimitive.long, file.name)
        }
    }
}
