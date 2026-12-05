package org.ecangi.agent.iaaa.deepmemory

import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest

/**
 * Forward-only restore checkpoint. It contains no backup payload, passphrase, URI or user values.
 * If interrupted, only an explicit re-selection of the same backup can resume. A stage may be
 * repeated if interruption happened before its checkpoint, so store merge operations must be idempotent.
 */
internal class MemoryRestoreJournal(private val file: File, private val stageCount: Int = 4) {
    init { require(stageCount == 4 || stageCount == 5) }
    private val header = if (stageCount == 4) "EAGLE-RESTORE-1" else "EAGLE-RESTORE-2"
    private val syntax = Regex("""$header ([0-9a-f]{64}) ([0-$stageCount])""")

    fun pending(): Boolean = file.exists()

    private fun fingerprint(backup: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(backup).joinToString("") { "%02x".format(it) }

    private fun checkpoint(id: String, next: Int) {
        val tmp = File(file.parentFile, "${file.name}.new")
        FileOutputStream(tmp).use { out ->
            out.write("$header $id $next".toByteArray(Charsets.US_ASCII))
            out.fd.sync()
        }
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        syncDirectory()
    }

    private fun syncDirectory() {
        FileChannel.open(file.absoluteFile.parentFile!!.toPath(), StandardOpenOption.READ).use { it.force(true) }
    }

    /** Validates an in-progress restore before the caller touches any live store or key. */
    fun nextStage(backup: ByteArray): Int {
        if (!pending()) return 0
        val record = if (file.isFile && file.length() < 128) syntax.matchEntire(file.readText(Charsets.US_ASCII)) else null
        if (record == null) throw SecureJson.Damaged("The restore checkpoint cannot be read. No stores were changed by this attempt.")
        if (record.groupValues[1] != fingerprint(backup))
            throw SecureJson.Damaged("An earlier restore is unfinished. Select the same backup file to continue.")
        return record.groupValues[2].toInt()
    }

    /** Must be called under the same lock used to exclude automatic backups. */
    fun apply(backup: ByteArray, stages: List<() -> Unit>): Boolean = runBlocking {
        applySuspending(backup, stages.map { stage -> suspend { stage() } })
    }

    suspend fun applySuspending(backup: ByteArray, stages: List<suspend () -> Unit>): Boolean {
        require(stages.size == stageCount)
        val resuming = pending()
        val next = nextStage(backup)
        val id = fingerprint(backup)
        if (!resuming) checkpoint(id, 0)
        for (index in next until stageCount) {
            stages[index]()
            checkpoint(id, index + 1)
        }
        Files.delete(file.toPath())
        syncDirectory()
        return resuming
    }
}
