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

    private fun read(): CommitmentState {
        var state: CommitmentState? = null
        val readable = try {
            val existed = SecureJson.exists(file)
            SecureJson.read(file) { state = CommitmentState.decode(JSONObject(it)) }
            state != null || !existed
        } catch (_: SecureJson.Damaged) {
            false
        }
        return if (readable) state ?: CommitmentState() else OFF
    }

    fun change(edit: (CommitmentState) -> CommitmentState): CommitmentState = synchronized(LOCK) {
        val before = read()
        val after = edit(before)
        if (after != before) SecureJson.write(file, CommitmentState.encode(after).toString())
        after
    }

    companion object {
        const val FILE_NAME = "commitment_engine.json"
        private val LOCK = Any()
        private val OFF = CommitmentState(CommitmentSettings(on = false))
    }
}
