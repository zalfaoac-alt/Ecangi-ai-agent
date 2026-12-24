package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.deepmemory.SecureJson
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A damaged data file must never crash the app and never be silently overwritten:
 * it is renamed aside (kept for recovery), a fresh file starts, and the owner is told.
 */
object StorageRecovery {
    private val notes = CopyOnWriteArrayList<String>()

    /** How a file is renamed; tests make it fail. */
    @Volatile internal var rename: (File, File) -> Boolean = File::renameTo

    /** [moveAside], for a caller that writes next: when the file could not be kept, nothing may replace it. */
    fun keepOrRefuse(file: File, what: String) {
        if (file.exists() && moveAside(file, what) == null)
            throw SecureJson.Damaged("$what could not be read or set aside; nothing was written over it")
    }

    /** Renames the unreadable file to "<name>.damaged-<time>" and records a notice for the owner. */
    fun moveAside(file: File, what: String, now: Long = System.currentTimeMillis()): File? {
        if (!file.exists()) return null
        val target = File(file.parentFile, file.name + ".damaged-" + freeTime(file, ".damaged-", now))
        val moved = rename(file, target)
        notes += if (moved) "$what could not be read. It was kept as ${target.name} and a fresh one was started."
            else "$what could not be read and could not be set aside; nothing was overwritten."
        return if (moved) target else null
    }

    /** [now], or the next time no kept file of [file] (or of its [parts]) has yet: a rename would replace that one. */
    fun freeTime(file: File, suffix: String, now: Long = System.currentTimeMillis(), parts: List<String> = listOf("")) =
        generateSequence(now) { it + 1 }.first { at -> parts.none { File(file.path + it + suffix + at).exists() } }

    /** A notice from a store that keeps its own damaged text. */
    fun report(notice: String) { notes.addIfAbsent(notice) }

    /** Notices not yet shown; each is returned once. */
    fun takeNotes(): List<String> {
        val out = notes.toList()
        notes.removeAll(out.toSet())
        return out
    }

    /** Complete-or-nothing write: temporary file, flush to disk, then atomic rename. */
    fun writeAtomically(file: File, text: String) {
        val dir = file.absoluteFile.parentFile ?: throw IllegalStateException("No directory for $file")
        check(dir.isDirectory || dir.mkdirs()) { "Directory unavailable" }
        val temp = File.createTempFile(file.name + "-", ".tmp", dir)
        try {
            FileOutputStream(temp).use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }
}
