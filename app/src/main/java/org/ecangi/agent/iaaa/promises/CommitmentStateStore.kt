package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONObject
import java.io.File

/**
 * Sealed on this phone, outside the backup: permissions to read sources and folders are given again on a new phone.
 * When the file cannot be read, the engine stays off rather than assume what the owner had chosen.
 */
internal class CommitmentStateStore(dir: File) {
    private val file = File(dir, FILE_NAME)

    fun load(): CommitmentState = synchronized(LOCK) { read() }

    /** His permission for [source] (or for the engine itself) as it is now; null when he does not give it. */
    fun grant(source: CommitmentSource?): CommitmentGrant? = synchronized(LOCK) {
        val settings = read().settings
        val given = if (source == null) settings.on else settings.allows(source)
        if (given) CommitmentGrant(source, CommitmentConsent.version(source)) else null
    }

    /** False when the owner's choices are saved but cannot be read: the engine is off and must say so. */
    fun readable(): Boolean = synchronized(LOCK) { read() !== OFF }

    private fun read(): CommitmentState {
        var state: CommitmentState? = null
        val readable = try {
            val existed = SecureJson.exists(file)
            SecureJson.read(file) { state = CommitmentState.decode(JSONObject(it)) }
            // Damaged choices are set aside when they are read: with none in their place, they are still unreadable.
            state != null || !existed && file.absoluteFile.parentFile?.list().orEmpty().none { it.startsWith(ASIDE) }
        } catch (_: SecureJson.Damaged) {
            false
        }
        return if (readable) state ?: CommitmentState() else OFF
    }

    fun change(edit: (CommitmentState) -> CommitmentState): CommitmentState = synchronized(LOCK) {
        val before = read()
        val after = edit(before)
        // Counted before it is written: work under the old choice ends first.
        CommitmentConsent.changed(before.settings, after.settings)
        if (after != before) SecureJson.write(file, CommitmentState.encode(after).toString())
        after
    }

    companion object {
        const val FILE_NAME = "commitment_engine.json"
        private const val ASIDE = "$FILE_NAME.damaged-"
        private val LOCK = Any()
        private val OFF = CommitmentState(CommitmentSettings(on = false))
    }
}
