package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import java.io.File
import org.ecangi.agent.iaaa.MemoryProvider
import org.ecangi.agent.iaaa.learning.ExperienceObserver
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.json.JSONArray
import org.json.JSONObject

/** Backup capture and writing. Production callers retain MemoryBackup's storage lock. */
internal object BackupSnapshot {
    fun explicitMemory(context: Context) = MemoryProvider.getOrInit { File(context.filesDir, "sovereign_memory.json") }

    suspend fun writeCopies(context: Context, everywhere: Boolean): Boolean {
        val rings = RecoveryKeyring.of(context)
        val ledger = BackupLedger(context)
        return BackupRun.reported(ledger) {
            val ring = rings.state()
            when {
                MemoryBackup.held(context) -> BackupRun.refuse(ledger, BackupProblem.RESTORE_PENDING)
                ring == null && !rings.enrolled() -> BackupRun.refuse(ledger, BackupProblem.NO_CREDENTIAL)
                else -> BackupRun.write(ledger, ring!!, snapshot(context)!!.toString(), everywhere) {
                    ExperienceObserver.whenSecured(context, it) }
            }
        }
    }

    suspend fun snapshot(context: Context): JSONObject? {
        if (!ExperienceObserver.secured(context)) return null   // a copy without it would not be complete (AL-01-R2)
        val facts = DeepMemory.facts(context)
        val sessions = ChatHistoryManager.loadSessions(context)
        val summaries = DeepMemory.summaries(context).toJson()
        // Never write a backup from memory that could not be read: it would replace the one good copy.
        if (DeviceKey.lost || !facts.healthy() || ChatHistoryManager.unreadable || DeepMemory.summaries(context).damaged) return null
        val explicit = explicitMemory(context).snapshotForBackup()
        val copy = MemoryBackup.build(facts.backupJson() ?: return null, summaries, sessions)
            .put("version", 2).put(ExplicitMemoryBackup.FIELD, ExplicitMemoryBackup.encode(explicit))
            .put("projects", JSONArray().apply { org.ecangi.agent.iaaa.projects.ProjectTools.store(context).all()
                .forEach { put(BackupSecretValues.objectCopy(org.ecangi.agent.iaaa.projects.ProjectStore.encode(it))) } })
            .put(BackupExtras.FIELD, BackupExtras.export(BackupExtras.Stores.forApp(context)))
        // Looked at last: one found broken while it was read here is a loss he decides about, never an empty section.
        return copy.takeIf { VaultRouting.lostFiles(context.filesDir, SecureJson.acknowledgedAt).isEmpty() }
    }

}
