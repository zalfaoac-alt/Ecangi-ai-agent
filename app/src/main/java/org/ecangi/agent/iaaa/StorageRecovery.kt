package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.deepmemory.SecureJson
import java.io.File
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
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

    private val locks = ConcurrentHashMap<String, Any>()

    /** One lock per file for all of Eagle, so two objects over the same file never lose each other's change. */
    fun lockOf(file: File): Any =
        locks.computeIfAbsent(runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)) { Any() }

    /** Complete-or-nothing write: temporary file, flush to disk, then atomic rename. */
    fun writeAtomically(file: File, text: String) = writeAtomically(file, text.toByteArray(Charsets.UTF_8))

    fun writeAtomically(file: File, bytes: ByteArray) {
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

    /**
     * A new file under a name that must be free: [write] fills a hidden file beside it, which takes the name only when
     * it is complete and on the disk. Whatever stops it (an error, a full phone, a crash) leaves no half file there.
     */
    private val stagingLock = Any()
    private val activeStaging = mutableSetOf<String>()

    private fun stagingIdentity(file: File) = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)

    fun <T> land(target: File, write: (File) -> T): T {
        val dir = checkNotNull(target.absoluteFile.parentFile) { "No directory for $target" }
        return withStaging(dir) { staging ->
            val made = write(staging)
            FileChannel.open(staging.toPath(), StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS).use { it.force(true) }
            synchronized(lockOf(target)) { Files.move(staging.toPath(), target.toPath()) }
            made
        }
    }

    /** Registers a scratch file for the lifetime of its writer, including publication under a chosen name. */
    internal fun <T> withStaging(dir: File, work: (File) -> T): T {
        check(dir.isDirectory || dir.mkdirs()) { "Directory unavailable" }
        val staging = synchronized(stagingLock) {
            File.createTempFile(UNFINISHED, ".tmp", dir).also { activeStaging += stagingIdentity(it) }
        }
        val identity = stagingIdentity(staging)
        try {
            return work(staging)
        } finally {
            synchronized(stagingLock) {
                staging.delete()
                activeStaging.remove(identity)
            }
        }
    }

    /** Removes what a crash left unfinished in [dirs]: only hidden files of [land] and its likes, started before [before]. */
    fun sweepUnfinished(dirs: List<File>, before: Long): Int = synchronized(stagingLock) {
        dirs.sumOf { dir ->
            dir.listFiles().orEmpty().count {
                it.isFile && it.name.startsWith(UNFINISHED) && it.name.endsWith(".tmp") &&
                    stagingIdentity(it) !in activeStaging && it.lastModified() < before && it.delete()
            }
        }
    }

    private const val UNFINISHED = ".pending-"
}
