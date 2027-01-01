package io.github.sdnick484.dipstick.android

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileExportStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `the next number is one past the highest for that prefix`() {
        val store = FileExportStore { folder.root }
        assertEquals(1, store.nextNumber("probe-A-full-"))

        for (name in listOf("probe-A-full-1.jsonl", "probe-A-full-10.jsonl", "probe-B-full-12.jsonl", "probe-A-full-x.jsonl")) {
            folder.newFile(name)
        }
        assertEquals(11, store.nextNumber("probe-A-full-"))
        assertEquals(13, store.nextNumber("probe-B-full-"))
        assertEquals(1, store.nextNumber("probe-A-start_capture-"))
    }

    @Test
    fun `a blanked export uses up its number too`() {
        val store = FileExportStore { folder.root }
        folder.newFile("probe-A-full-1-blanked.jsonl")
        assertEquals(2, store.nextNumber("probe-A-full-"))
        folder.newFile("probe-A-full-2.jsonl")
        folder.newFile("probe-A-full-3-blanked.jsonl")
        assertEquals(4, store.nextNumber("probe-A-full-"))
    }

    @Test
    fun `save puts the text in the exports directory`() {
        val store = FileExportStore { folder.root }
        store.save("probe-A-full-1.jsonl", "text\n")
        assertEquals("text\n", folder.root.resolve("probe-A-full-1.jsonl").readText())
        assertEquals(folder.root.resolve("probe-A-full-1.jsonl"), store.file("probe-A-full-1.jsonl"))
    }

    @Test
    fun `no storage is an IOException`() {
        val store = FileExportStore { null }
        assertThrows(IOException::class.java) { store.save("probe-A-full-1.jsonl", "text") }
        assertEquals(1, store.nextNumber("probe-A-full-"))
    }
}
