package org.ecangi.agent.iaaa.deepmemory
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.ecangi.agent.iaaa.MemoryProvider
import org.ecangi.agent.iaaa.learning.ExperienceObserver
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.ChatSession
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
/**
 * The owner's own copy of everything Eagle remembers: conversations, facts (with their history) and summaries.
 * Written into alternating encrypted files in every place he chooses, with dated copies beside them. The preceding
 * good file is never touched by the current write. Any one of his credentials opens it on a new phone, and nothing
 * else does ([BackupEnvelope]). No backup is written before he sets the first credential. Older readable files
 * (Eagle-memory.json/.md) can still be restored. Keys are never included.
 */
object MemoryBackup {
    internal const val EMPTY_RESTORE_RESULT = "No memory records to restore."
    const val JSON_NAME = "Eagle-memory.json"
    const val MD_NAME = "Eagle-memory.md"
    const val SEALED_NAME = "Eagle-memory.eagle"
    private val storageLock = Mutex()
    private val restoreAccess = MemoryRestoreAccess()
    private fun explicitMemory(context: Context) = MemoryProvider.getOrInit { File(context.filesDir, "sovereign_memory.json") }

    /** Sets or replaces the backup passphrase. The old one is not needed: the backup key stays on this phone. */
    fun setPassphrase(context: Context, pass: CharArray): Boolean {
        require(pass.size >= 8) { "at least 8 characters" }
        return setCredential(context, Credential.PASSPHRASE, pass)
    }

    /** Never while copies are being written: a copy begun under the old key would end after the replacement. */
    internal fun setCredential(context: Context, credential: Credential, secret: CharArray): Boolean =
        kotlinx.coroutines.runBlocking { storageLock.withLock { RecoveryKeyring.of(context).set(credential, secret) } }

    fun hasPassphrase(context: Context): Boolean =
        runCatching { Credential.PASSPHRASE in RecoveryKeyring.of(context).state()!!.credentials }.getOrDefault(false)
    /** Pure: the sealed backup of [json], verified by opening it again before it is written anywhere. */
    fun seal(key: javax.crypto.SecretKey, salt: ByteArray, json: String): ByteArray =
        MemoryCrypto.sealBackup(key, salt, json.toByteArray(Charsets.UTF_8))

    fun openBytes(bytes: ByteArray, pass: CharArray?): String =
        if (MemoryCrypto.isBackup(bytes)) String(MemoryCrypto.openBackup(requireNotNull(pass) { "passphrase needed" }, bytes), Charsets.UTF_8)
        else String(bytes, Charsets.UTF_8)

    fun folder(context: Context): Uri? = BackupLedger(context).uris(BackupTarget.FOLDER).firstOrNull()
    fun setFolder(context: Context, tree: Uri) = BackupLedger(context).grant(BackupTarget.FOLDER, listOf(tree))
    fun build(facts: JSONArray, summaries: JSONObject, sessions: List<ChatSession>,
              now: Long = System.currentTimeMillis()): JSONObject = BackupContent.build(facts, summaries, sessions, now)
    fun masked(sessions: List<ChatSession>): List<ChatSession> = BackupContent.masked(sessions)
    fun markdown(facts: List<FactStore.Fact>, sessions: List<ChatSession>) = BackupContent.markdown(facts, sessions)
    fun mergeSessions(mine: List<ChatSession>, incoming: List<ChatSession>): List<ChatSession> =
        BackupContent.mergeSessions(mine, incoming)

    /** true = every place he chose outside Eagle holds this snapshot. Why not, and since when: [BackupLedger]. */
    suspend fun autoBackup(context: Context, everywhere: Boolean = false): Boolean =
        storageLock.withLock { writeCopies(context, everywhere) }

    private suspend fun writeCopies(context: Context, everywhere: Boolean): Boolean {
        val rings = RecoveryKeyring.of(context)
        val ledger = BackupLedger(context)
        return BackupRun.reported(ledger) {
            val ring = rings.state()
            when {
                held(context) -> BackupRun.refuse(ledger, BackupProblem.RESTORE_PENDING)
                ring == null && !rings.enrolled() -> BackupRun.refuse(ledger, BackupProblem.NO_CREDENTIAL)
                else -> BackupRun.write(ledger, ring!!, snapshot(context)!!.toString(), everywhere) {
                    ExperienceObserver.whenSecured(context, it) }
            }
        }
    }

    /** A file the owner keeps apart from the phone; opened by any of his credentials. */
    suspend fun saveOffline(context: Context, target: Uri): Boolean = storageLock.withLock {
        val ring = RecoveryKeyring.of(context).state()
        if (ring == null || held(context)) return@withLock false
        snapshot(context)?.let { BackupRun.offline(context, ring, it.toString(), target) { report ->
            ExperienceObserver.whenSecured(context, report) } } ?: false
    }

    /** Opens the newest copy on this phone with what he typed, as a new phone would. */
    internal suspend fun checkCredential(context: Context, secret: CharArray): Credential = storageLock.withLock {
        val rings = RecoveryKeyring.of(context)
        val phone = BackupLedger(context).phone
        // After a credential was replaced the backup key is new; what he types is proven against a copy under that key.
        val joined = rings.rejoin(secret)
        val current = rings.state()?.header?.id
        val missing = current != null && phone.newest() != null && phone.newest(current) == null
        if (joined || missing) writeCopies(context, everywhere = true)
        RecoveryRehearsal.run(rings, phone, secret)
    }

    /** [LostKeyRecovery.prepare] with no backup, restore or change to memory beside it. */
    internal suspend fun prepareAfterLoss(context: Context, backup: ByteArray, secret: CharArray): Int =
        storageLock.withLock { restoreAccess.exclusive { LostKeyRecovery.prepare(context, backup, secret) } }

    suspend fun exportTransfer(context: Context, target: Uri, pass: CharArray) {
        try {
            storageLock.withLock {
                if (held(context)) throw PhoneTransferFile.Problem(PhoneTransferFile.Failure.RESTORE_PENDING)
                val data = PhoneTransferFile.protect(PhoneTransferFile.Failure.MEMORY_UNREADABLE) {
                    checkNotNull(snapshot(context)).also { check(it.getJSONObject(BackupExtras.FIELD).let { extras ->
                        !extras.optBoolean("sources_unreadable") && !extras.optBoolean("provider_settings_unreadable") }) }
                }
                PhoneTransferFile.write(context, target, pass, data.toString())
                if (!ExperienceObserver.whenSecured(context) {})
                    throw PhoneTransferFile.Problem(PhoneTransferFile.Failure.MEMORY_UNREADABLE)
            }
        } finally { pass.fill('\u0000') }
    }

    private suspend fun snapshot(context: Context): JSONObject? {
        if (!ExperienceObserver.secured(context)) return null   // a copy without it would not be complete (AL-01-R2)
        val facts = DeepMemory.facts(context)
        val sessions = ChatHistoryManager.loadSessions(context)
        val summaries = DeepMemory.summaries(context).toJson()
        // Never write a backup from memory that could not be read: it would replace the one good copy.
        if (DeviceKey.lost || !facts.healthy() || ChatHistoryManager.unreadable || DeepMemory.summaries(context).damaged) return null
        val explicit = explicitMemory(context).snapshotForBackup()
        val copy = build(facts.backupJson() ?: return null, summaries, sessions)
            .put("version", 2).put(ExplicitMemoryBackup.FIELD, ExplicitMemoryBackup.encode(explicit))
            .put("projects", JSONArray().apply { org.ecangi.agent.iaaa.projects.ProjectTools.store(context).all()
                .forEach { put(BackupSecretValues.objectCopy(org.ecangi.agent.iaaa.projects.ProjectStore.encode(it))) } })
            .put(BackupExtras.FIELD, BackupExtras.export(BackupExtras.Stores.forApp(context)))
        // Looked at last: one found broken while it was read here is a loss he decides about, never an empty section.
        return copy.takeIf { VaultRouting.lostFiles(context.filesDir, SecureJson.acknowledgedAt).isEmpty() }
    }

    private fun restoreJournal(context: Context, stages: Int = 4, baselined: Boolean = false) =
        MemoryRestoreJournal(File(context.filesDir, "memory-restore-progress"), stages, baselined)
    fun restorePending(context: Context): Boolean = restoreJournal(context).pending()
    /** No copy is made of a half restored memory, nor of the empty one that stands where a lost one is awaited. */
    internal fun held(context: Context): Boolean = restorePending(context) || LostKeyRecovery.unfinished(context)

    fun holdIfPending(context: Context) { SecureJson.restoreHeld = restorePending(context) }

    /** A change to memory: waits its turn and any running restore. [unfinished]: a restore needs him first. */
    internal suspend fun <T> changeMemory(context: Context, unfinished: T, block: suspend () -> T): T =
        restoreAccess.change({ restorePending(context) }, unfinished, block)

    internal inline fun <T> stableLocalMemory(context: Context, fallback: T, block: () -> T): T =
        restoreAccess.localOr({ restorePending(context) }, fallback, block)

    @androidx.annotation.VisibleForTesting @Volatile internal var afterStage: (suspend (String) -> Unit)? = null

    suspend fun restore(context: Context, file: Uri, pass: CharArray? = null, transfer: Boolean = false): String = try {
        storageLock.withLock {
            restoreAccess.exclusive {
                restoreBytes(context, if (transfer) PhoneTransferFile.read(context, file)
                    else context.contentResolver.openInputStream(file)?.use(MemoryBackupSlots::boundedRead)
                        ?: error("cannot read"), pass, transfer)
            }
        }
    } catch (e: CancellationException) { throw e }
    catch (e: Exception) {
        if (!transfer || e is PhoneTransferFile.Problem) throw e
        val kind = if (restorePending(context)) PhoneTransferFile.Failure.RESTORE_PENDING else PhoneTransferFile.Failure.STORAGE_WRITE_FAILED
        throw PhoneTransferFile.Problem(kind, cause = e)
    } finally { pass?.fill('\u0000') }   // C2 (9): the passphrase does not stay in memory

    /** The restore itself, under the locks of [restore]. */
    @androidx.annotation.VisibleForTesting
    internal suspend fun restoreBytes(context: Context, bytes: ByteArray, pass: CharArray?,
                                      transfer: Boolean = false): String {
        // Refuse invalid input before touching any store, key or checkpoint.
        val input = if (transfer) PhoneTransferFile.parse(bytes, pass) else try {
            MemoryRestoreInput.parse(openBytes(bytes, pass))
        } catch (e: CancellationException) { throw e }
            catch (e: Exception) { throw SecureJson.Damaged("This backup cannot be used (wrong passphrase, damaged, incomplete or " +
                "from an unsupported version). Nothing on this phone was changed.", e) }
        require(input.extras?.schedules.isNullOrEmpty() || MemoryCrypto.isBackup(bytes)) { "Reminders require encrypted backup" }
        require(input.explicit == null || MemoryCrypto.isBackup(bytes)) { "Explicit notes require an encrypted Eagle backup" }
        val result = applyInput(context, bytes, input, decides = true)
        afterStage?.invoke("committed")
        // His credentials go on working here, so protection does not start from nothing on a new phone.
        if (pass != null && BackupEnvelope.isEnvelope(bytes)) runCatching {
            RecoveryKeyring.of(context).adopt(BackupEnvelope.open(pass, bytes), System.currentTimeMillis()) }
        // Last: until here a restart still says that the memory of the lost key has to be restored.
        if (!input.empty) LostKeyRecovery.restored(context)
        return result
    }

    /** Checkpoint each stage and read all records back under the restore lock. */
    private suspend fun applyInput(context: Context, bytes: ByteArray, input: MemoryRestoreInput, decides: Boolean): String {
        require(input.extras?.usageHistoryIncomplete != true || MemoryCrypto.isBackup(bytes)) {
            "Usage recovery evidence requires an encrypted Eagle backup"
        }
        val hasPromises = !input.extras?.promises.isNullOrEmpty()
        require((!hasPromises && (input.extras?.providerSettings?.length() ?: 0) == 0) || MemoryCrypto.isBackup(
            bytes)) { "Promises and provider settings require an encrypted Eagle backup" }
        val count = 4 + (if (input.explicit == null) 0 else 1) + (if (input.extras == null) 0 else 1)
        // C2-AUD-02: only a checkpoint written by an earlier version (no "B" mark) may be verified without a baseline.
        val probe = restoreJournal(context, count, baselined = true)
        val legacyCheckpoint = probe.pending() && File(context.filesDir, "memory-restore-progress").exists() && !probe.baselinedRecord()
        val journal = if (legacyCheckpoint) restoreJournal(context, count, baselined = false) else probe
        val at = journal.nextStage(bytes) // reject a different file before accessing or rotating a store
        if (input.empty) return EMPTY_RESTORE_RESULT
        DeviceKey.init(context)
        if (DeviceKey.get() == null) throw SecureJson.Damaged(
            if (DeviceKey.lost) "The device key was lost. Prepare the recovery first (memory screen); no existing stores were replaced."
            else "The device key is unavailable. Unlock the current profile and try again; no existing stores were replaced."
        )
        // Only this coroutine may write during the restore window (C2 concurrency), on whatever thread it resumes.
        return kotlinx.coroutines.withContext(SecureJson.restoreWriter.asContextElement(true)) {
            // Choosing to restore is the owner's decision about records set aside, but the damaged state is cleared only
            // once the whole restore succeeded and was verified (C1, C2): a failed or partial restore leaves it reported.
            VaultInstaller.underOwnerRestore(decides) {
                MemoryRestoreDestination.verify(context.filesDir)
                val explicit = explicitMemory(context).also { if (input.explicit != null) it.snapshotForBackup() }
                val summaryStore = DeepMemory.summaries(context)
                val projectStore = org.ecangi.agent.iaaa.projects.ProjectTools.store(context)
                val extrasStores = BackupExtras.Stores.forApp(context)
                suspend fun actual() = MemoryRestoreVerification.Actual(DeepMemory.facts(context), summaryStore.toJson(),
                    ChatHistoryManager.loadSessions(context), projectStore.all(),
                    MemoryRestoreVerification.snapshotForRestore(explicit, input.explicit != null), extrasStores)
                // C2-AUD-02: what was here before, as digests (sealed), so the result is checked for content, not presence.
                val baselineFile = File(context.filesDir, "memory-restore-baseline.enc")
                if (!journal.pending() || journal.neverStarted(bytes)) {
                    // Never repair an omitted store or trust an unsealed input with recovery authority.
                    if (decides && input.extras != null && MemoryCrypto.isBackup(bytes)) extrasStores.usage.prepareOwnerRestore()
                    MemoryRestoreVerification.Baseline.write(baselineFile,
                        MemoryRestoreVerification.Baseline.capture(actual(), hasPromises, input.extras, attemptedNotes = true))
                }
                else {
                    if (!legacyCheckpoint) {
                        val before = requireRestoreBaseline(baselineFile)
                        try { RestoreUsageRecovery.restoreMissing(before, extrasStores.usage) }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) { throw SecureJson.Damaged("Local usage recovery could not be verified. " +
                            "The restore remains pending; no existing usage days were overwritten.", e) }
                    }
                    if (at == count) journal.rewind(bytes)   // applied but not verified: apply again, then verify
                }
                SecureJson.restoreHeld = true
                var step = "checkpoint"
                var facts = 0
                var conversations = 0
                var projects = 0
                var extra: BackupExtras.Counts? = null
                val resumed = try {
                    val stages = mutableListOf<suspend () -> Unit>(
                        { step = "facts"; facts = DeepMemory.facts(context).mergeFrom(input.facts); afterStage?.invoke(step) },
                        { step = "summaries"; summaryStore.mergeFrom(input.summaries); afterStage?.invoke(step) },
                        { step = "conversations"; val (before, after) = ChatHistoryManager.update(context) { mine -> mergeSessions(mine, input.sessions) }
                            conversations = after - before; afterStage?.invoke(step) },
                        { step = "projects"; projects = projectStore.mergeFrom(input.projects); afterStage?.invoke(step) }
                    )
                    input.explicit?.let { notes -> stages += { step = "explicit notes"; explicit.mergeBackup(notes); afterStage?.invoke(step) } }
                    input.extras?.let { parsed -> stages += { step = "ledgers and settings"; extra = BackupExtras.restore(extrasStores, parsed); afterStage?.invoke(step) } }
                    journal.applyStages(bytes, stages).also { afterStage?.invoke("applied") }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    throw SecureJson.Damaged("Restore did not complete ($step). Select the same backup file to resume: nothing already " +
                        "here is replaced or duplicated. Automatic backup is held while any checkpoint remains.", e)
                }
                val baseline = if (legacyCheckpoint) readRestoreBaseline(baselineFile) else requireRestoreBaseline(baselineFile)
                input.extras?.schedules?.takeIf { it.isNotEmpty() }?.let { entries ->
                    val saved = extrasStores.schedules.transferSnapshot().associateBy { it.id }
                    check(entries.all { saved[it.id]?.copy(awaitingActivation = false) == it }) { "Transferred reminders differ" }
                }
                val check = MemoryRestoreVerification.verify(input, actual(), baseline)
                if (check.missing.isNotEmpty()) throw SecureJson.Damaged("Restore could not be verified: missing or different after restoring: " +
                    check.missing.joinToString(", ") + ". It is not reported as restored and stays pending; select the same backup file again.")
                val absent = MemoryRestoreVerification.notInBackup(input)
                val note = check.left + if (absent.isEmpty()) "" else " Not in this backup: " + absent.joinToString("; ") + "."
                val verified = if (baseline == null) " (checked for presence only: started by an earlier version)"
                    else " (captured sections: restored ${check.restored}, kept local ${check.preserved}, excluded by rule ${check.excluded})"
                val counts = extra?.let { ", usage days: ${it.days}, sources: ${it.sources}, improvement events: ${it.events}, decisions: ${it.decisions}, settings: ${it.settings}" } ?: ""
                (if (resumed) "Restore completed and verified$verified. Counts are not reported for a resumed restore."
                else "Restore verified$verified. facts: $facts, conversations: $conversations, projects: $projects$counts") + note
            }
        }.also {
            // Verified and the owner's decision recorded (underOwnerRestore): only now the restore stops being pending.
            afterStage?.invoke("verified")
            journal.commit()
            File(context.filesDir, "memory-restore-baseline.enc").delete()
            SecureJson.restoreHeld = false
        }
    }

    private fun readRestoreBaseline(file: File): MemoryRestoreVerification.Baseline? =
        runCatching { MemoryRestoreVerification.Baseline.read(file) }.getOrElse {
            throw SecureJson.Damaged("The restore's record of what was here before cannot be read; it is not reported as restored and stays pending.", it)
        }

    private fun requireRestoreBaseline(file: File): MemoryRestoreVerification.Baseline =
        readRestoreBaseline(file) ?: throw SecureJson.Damaged("The restore's record of what was here before is " +
            "missing; the result cannot be checked, so it is not reported as restored and stays pending.")

    /**
     * C2 (11): the owner merges a kept record (set aside, conflict or unreadable copy) into his memory through the same
     * checkpointed, verified restore path. Nothing here is replaced; the kept copy stays until he deletes it.
     */
    suspend fun importKept(context: Context, item: VaultQuarantine.Item): String = storageLock.withLock {
        restoreAccess.exclusive {
            val json = VaultQuarantine.asBackup(item, VaultQuarantine.text(item))
            val bytes = json.toByteArray(Charsets.UTF_8)
            applyInput(context, bytes, MemoryRestoreInput.parse(json), decides = false)
        }
    }

    /** The owner's own request: remove the older readable copies (Eagle-memory.json/.md) from his folder. */
    fun deleteReadable(context: Context): Int {
        val tree = folder(context) ?: return 0
        val resolver = context.contentResolver
        val parentId = DocumentsContract.getTreeDocumentId(tree)
        var n = 0
        resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId),
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            while (c.moveToNext()) if (c.getString(1) == JSON_NAME || c.getString(1) == MD_NAME)
                if (runCatching { DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))) }.getOrDefault(false)) n++
        }
        return n
    }
}
