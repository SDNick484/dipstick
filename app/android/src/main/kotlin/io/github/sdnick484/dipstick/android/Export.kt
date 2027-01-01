package io.github.sdnick484.dipstick.android

import java.io.File
import java.io.IOException

/** Where finished exports go. Only redacted text may be given to it. */
interface ExportStore {
    /** The next unused number for the files named [prefix], a number, perhaps [BLANKED], and ".jsonl". */
    fun nextNumber(prefix: String): Int

    /** Throws `IOException` when the file cannot be written. */
    fun save(name: String, text: String)
}

/** Ends the name, before the extension, of an export whose replies were all left out. */
const val BLANKED = "-blanked"

private const val EXTENSION = ".jsonl"

/** Keeps exports as files. [directory] gives null while there is no storage to write to. */
class FileExportStore(private val directory: () -> File?) : ExportStore {
    override fun nextNumber(prefix: String): Int {
        val used = directory()?.list().orEmpty()
            .filter { it.startsWith(prefix) && it.endsWith(EXTENSION) }
            .mapNotNull { it.removePrefix(prefix).removeSuffix(EXTENSION).removeSuffix(BLANKED).toIntOrNull() }
        return (used.maxOrNull() ?: 0) + 1
    }

    override fun save(name: String, text: String) = file(name).writeText(text)

    fun file(name: String): File = (directory() ?: throw IOException("no storage")).resolve(name)
}
