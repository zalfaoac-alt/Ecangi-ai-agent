package org.ecangi.agent.iaaa

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A damaged data file must never crash the app and never be silently overwritten:
 * it may be renamed aside (kept for recovery), and the owner is told. Callers decide whether recovery can proceed.
 */
object StorageRecovery {
    private val notes = CopyOnWriteArrayList<String>()

    /** Moves unreadable bytes aside without replacing a prior recovery artifact. */
    @Synchronized fun moveAside(file: File, what: String, now: Long = System.currentTimeMillis()): File? {
        if (!file.exists()) return null
        val preferred = File(file.parentFile, file.name + ".damaged-" + now)
        val target = if (!preferred.exists()) preferred else File(file.parentFile, preferred.name + "-" + java.util.UUID.randomUUID())
        val moved = runCatching { Files.move(file.toPath(), target.toPath()) }.isSuccess
        notes += if (moved) "$what could not be read. It was kept as ${target.name}."
            else "$what could not be read and could not be set aside; nothing was overwritten."
        return if (moved) target else null
    }

    internal fun reportRecovered(what: String) {
        val notice = "$what was recovered from an earlier verified copy; newer changes may be missing."
        notes.addIfAbsent(notice)
    }

    /** Notices not yet shown; each is returned once. */
    fun takeNotes(): List<String> {
        val out = notes.toList()
        notes.removeAll(out.toSet())
        return out
    }

    /** Complete-or-nothing write: temporary file, flush to disk, then atomic rename. */
    fun writeAtomically(file: File, text: String) = writeAtomically(file, text.toByteArray(Charsets.UTF_8))

    internal fun writeAtomically(file: File, bytes: ByteArray) {
        val dir = file.absoluteFile.parentFile ?: throw IllegalStateException("No directory for $file")
        check(dir.isDirectory || dir.mkdirs()) { "Directory unavailable" }
        val temp = File.createTempFile(file.name + "-", ".tmp", dir)
        try {
            FileOutputStream(temp).use { out ->
                out.write(bytes)
                out.fd.sync()
            }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }
}
