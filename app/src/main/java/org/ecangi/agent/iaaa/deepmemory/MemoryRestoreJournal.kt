package org.ecangi.agent.iaaa.deepmemory

import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest

/**
 * Forward-only restore checkpoint. It contains no backup payload, passphrase, URI or user values.
 * If interrupted, only an explicit re-selection of the same backup can resume. A stage may be
 * repeated if interruption happened before its checkpoint, so store merge operations must be idempotent.
 */
internal class MemoryRestoreJournal(private val file: File, private val stageCount: Int = 4,
                                    /** C2-AUD-02: this restore keeps a sealed baseline; its checkpoint says so ("B"). */
                                    private val baselined: Boolean = false) {
    private companion object {
        const val MIN_STAGES = 4
        const val MAX_STAGES = 6
        const val VERSION_OFFSET = 3
        const val MAX_RECORD_BYTES = 128L
        const val VERSION_GROUP = 1
        const val BASELINE_GROUP = 2
        const val FINGERPRINT_GROUP = 3
        const val NEXT_STAGE_GROUP = 4
    }

    init { require(stageCount in MIN_STAGES..MAX_STAGES) }
    private val header = "EAGLE-RESTORE-" + (stageCount - VERSION_OFFSET) + (if (baselined) "B" else "")
    // C2: ledgers and settings became the last stage. A checkpoint written by an earlier version (fewer stages, same
    // order) is still a valid position in the same backup, so every known header is read; the backup fingerprint
    // still decides whether it belongs to this file.
    // A checkpoint written for MORE stages than this restore has (another plan) is refused, never cut short.
    private val syntax = Regex("""EAGLE-RESTORE-([1-${stageCount - VERSION_OFFSET}])(B?) ([0-9a-f]{64}) ([0-$stageCount])""")

    private val staged = File(file.absoluteFile.parentFile, "${file.name}.new")



    // A lone staging file that is not the first record of a restore cannot prove that no store was modified.
    fun pending(): Boolean = !absent(file) || !absent(staged)

    /**
     * The phone stopped while the very first record was being written: every store is changed only after that record is
     * in place, so nothing was changed yet, and the same backup starts from the beginning. The record, or the part of
     * it that reached the disk, must be exactly the one [backup] writes; anything else stays refused.
     */
    fun neverStarted(backup: ByteArray): Boolean {
        val first = absent(file) && Files.isRegularFile(staged.toPath(), LinkOption.NOFOLLOW_LINKS) && staged.length() < MAX_RECORD_BYTES
        if (!first) return false
        val written = staged.readText(Charsets.US_ASCII)
        val id = fingerprint(backup)
        return (1..stageCount - VERSION_OFFSET).flatMap { listOf("EAGLE-RESTORE-$it", "EAGLE-RESTORE-${it}B") }.any { "$it $id 0".startsWith(written) }
    }



    private fun checkpoint(id: String, next: Int) {
        FileChannel.open(staged.toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE,
            StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS).use { out ->
            val bytes = ByteBuffer.wrap("$header $id $next".toByteArray(Charsets.US_ASCII))
            while (bytes.hasRemaining()) out.write(bytes)
            out.force(true)
        }
        Files.move(staged.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        syncDirectory(file)
    }



    /** Validates an in-progress restore before the caller touches any live store or key. */
    fun nextStage(backup: ByteArray): Int {
        if (!pending() || neverStarted(backup)) return 0
        val record = readCheckpoint(file, syntax, MAX_RECORD_BYTES)
        if (record.groupValues[FINGERPRINT_GROUP] != fingerprint(backup))
            throw SecureJson.Damaged("An earlier restore is unfinished. Select the same backup file to continue.")
        return record.groupValues[NEXT_STAGE_GROUP].toInt().also { check(it <= record.groupValues[VERSION_GROUP].toInt() + VERSION_OFFSET) { "invalid checkpoint" } }
    }

    /** Must be called under the same lock used to exclude automatic backups. */
    fun apply(backup: ByteArray, stages: List<() -> Unit>): Boolean = runBlocking {
        applySuspending(backup, stages.map { stage -> suspend { stage() } })
    }

    suspend fun applySuspending(backup: ByteArray, stages: List<suspend () -> Unit>): Boolean =
        applyStages(backup, stages).also { commit() }

    /**
     * C2-AUD-01: runs the remaining stages and KEEPS the checkpoint (at its last stage) so the restore stays pending
     * until [commit]: the caller verifies the result and records the owner's decision first. A verification failure or
     * an interruption before [commit] leaves the restore pending (no automatic backup, no ordinary writes).
     */
    suspend fun applyStages(backup: ByteArray, stages: List<suspend () -> Unit>): Boolean {
        require(stages.size == stageCount)
        val resuming = pending()
        val next = nextStage(backup)
        val id = fingerprint(backup)
        if (absent(file)) checkpoint(id, 0)
        for (index in next until stageCount) {
            stages[index]()
            checkpoint(id, index + 1)
        }
        return resuming
    }

    /**
     * C2-AUD-01: every stage ran but the result was not verified: selecting the same backup again re-applies every
     * stage (each merge only adds what is missing, so nothing is duplicated or replaced) and verifies again.
     */
    fun rewind(backup: ByteArray) {
        check(nextStage(backup) == stageCount) { "only a completed, unverified restore is re-applied" }
        checkpoint(fingerprint(backup), 0)
    }

    /**
     * Whether the pending checkpoint was written by a restore that keeps a baseline. A checkpoint without the mark
     * comes
     * from an earlier version (no baseline ever existed); one with it must never be verified without its baseline.
     */
    fun baselinedRecord(): Boolean {
        val text = if (Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS) && file.length() < MAX_RECORD_BYTES) file.readText(Charsets.US_ASCII) else ""
        val record = syntax.matchEntire(text) ?: throw SecureJson.Damaged("The restore checkpoint cannot be read. No stores were changed by this attempt.")
        return record.groupValues[BASELINE_GROUP] == "B"
    }

    /** The verified restore is final: the checkpoint is removed. */
    fun commit() {
        if (!pending()) return
        val record = if (Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS) && file.length() < MAX_RECORD_BYTES)
            syntax.matchEntire(file.readText(Charsets.US_ASCII)) else null
        check(record != null && record.groupValues[VERSION_GROUP].toInt() + VERSION_OFFSET == stageCount &&
            record.groupValues[NEXT_STAGE_GROUP].toInt() == stageCount && absent(staged)) {
            "Restore cannot be committed before its final checkpoint is established"
        }
        Files.deleteIfExists(file.toPath())
        syncDirectory(file)
    }
}

private fun absent(candidate: File) = Files.notExists(candidate.toPath(), LinkOption.NOFOLLOW_LINKS)

private fun fingerprint(backup: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(backup).joinToString("") { "%02x".format(it) }

private fun syncDirectory(file: File) {
    FileChannel.open(file.absoluteFile.parentFile!!.toPath(), StandardOpenOption.READ).use { it.force(true) }
}

private fun readCheckpoint(file: File, syntax: Regex, maxBytes: Long): MatchResult {
    if (absent(file)) throw SecureJson.Damaged("An earlier restore stopped before it began. Select the same backup " +
        "file to continue. No stores were changed by this attempt.")
    val record = if (Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS) && file.length() < maxBytes) syntax.matchEntire(file.readText(Charsets.US_ASCII)) else null
    if (record == null) throw SecureJson.Damaged("The restore checkpoint cannot be read. No stores were changed by this attempt.")
    return record
}
