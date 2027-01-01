package org.ecangi.agent.iaaa.deepmemory

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** How far the recovery from a lost key has come. One small file without memory content, secrets or addresses. */
internal class LostKeyJournal(private val root: File) {
    /** MOVING: files and keyring go aside. NEW_KEY: all of that is done. AWAITING_RESTORE: only that is left. */
    enum class Phase { MOVING, NEW_KEY, AWAITING_RESTORE }

    /** [since] names the folder, so an interrupted preparation goes on into the same one. */
    data class Step(val phase: Phase, val since: Long, val nothingToRestore: Boolean = false)

    private val file = File(root, NAME)

    /** null = no recovery under way. A file that cannot be understood still says that one is unfinished. */
    fun read(): Step? {
        if (!file.exists()) return null
        val words = runCatching { file.readText() }.getOrDefault("").split(' ')
        val phase = Phase.entries.firstOrNull { it.name == words.first() }
        val since = words.getOrNull(1)?.toLongOrNull()
        return if (phase == null || since == null) Step(Phase.AWAITING_RESTORE, 0)
            else Step(phase, since, words.getOrNull(2) == EMPTY)
    }

    /** On disk before it returns; the file is always the old step or the new one, never half of either. */
    fun write(step: Step) {
        val part = File(root, "$NAME.part")
        FileOutputStream(part).use {
            it.write("${step.phase} ${step.since}${if (step.nothingToRestore) " $EMPTY" else ""}".toByteArray())
            it.fd.sync()
        }
        Files.move(part.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    fun clear() { Files.deleteIfExists(file.toPath()) }

    private companion object {
        const val NAME = "eagle_lost_key_recovery"
        const val EMPTY = "EMPTY"
    }
}
