package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.ecangi.agent.iaaa.MemoryProvider
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.projects.ProjectStore
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The owner's own copy of everything Eagle remembers: conversations, facts (with their history) and summaries.
 * Written into alternating encrypted backup files in the folder he chooses (AES-256-GCM, key from his backup
 * passphrase). The preceding good file is never touched by the current write. It opens on a new phone with
 * that passphrase and nowhere without it. No backup is written until he sets a passphrase. Older readable files
 * (Eagle-memory.json/.md) can still be restored. Keys are never included.
 */
object MemoryBackup {
    const val JSON_NAME = "Eagle-memory.json"
    const val MD_NAME = "Eagle-memory.md"
    const val SEALED_NAME = "Eagle-memory.eagle"
    private const val PREFS = "deepmemory"
    private const val TREE = "backup_tree"
    private const val SALT = "backup_salt"
    private const val KEY = "backup_key"
    private val storageLock = Mutex()
    private val restoreAccess = MemoryRestoreAccess()

    private fun explicitMemory(context: Context) = MemoryProvider.getOrInit { File(context.filesDir, "sovereign_memory.json") }

    /** Sets (or changes) the backup passphrase: the derived key is kept on the phone sealed by Android Keystore. */
    fun setPassphrase(context: Context, pass: CharArray): Boolean {
        require(pass.size >= 8) { "at least 8 characters" }
        val device = DeviceKey.get() ?: return false
        val salt = MemoryCrypto.newSalt()
        val key = MemoryCrypto.passphraseKey(pass, salt)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(SALT, b64(salt)).putString(KEY, b64(MemoryCrypto.seal(device, key.encoded))).apply()
        return true
    }

    fun hasPassphrase(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains(KEY)

    private fun backupKey(context: Context): Pair<javax.crypto.SecretKey, ByteArray>? {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all
        val device = DeviceKey.get() ?: return null
        val sealed = (p[KEY] as? String)?.let(::unb64) ?: return null
        val salt = (p[SALT] as? String)?.let(::unb64) ?: return null
        return javax.crypto.spec.SecretKeySpec(MemoryCrypto.open(device, sealed), "AES") to salt
    }

    private fun b64(b: ByteArray) = android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP)
    private fun unb64(s: String) = android.util.Base64.decode(s, android.util.Base64.NO_WRAP)

    /** Pure: the sealed backup of [json], verified by opening it again before it is written anywhere. */
    fun seal(key: javax.crypto.SecretKey, salt: ByteArray, json: String): ByteArray =
        MemoryCrypto.sealBackup(key, salt, json.toByteArray(Charsets.UTF_8))

    /** Pure: the JSON text of a backup file — sealed (needs [pass]) or an older readable one. */
    fun openBytes(bytes: ByteArray, pass: CharArray?): String =
        if (MemoryCrypto.isBackup(bytes)) String(MemoryCrypto.openBackup(requireNotNull(pass) { "passphrase needed" }, bytes), Charsets.UTF_8)
        else String(bytes, Charsets.UTF_8)

    fun folder(context: Context): Uri? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(TREE, null)?.let(Uri::parse)

    fun setFolder(context: Context, tree: Uri) {
        context.contentResolver.takePersistableUriPermission(tree,
            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(TREE, tree.toString()).apply()
    }

    fun build(facts: JSONArray, summaries: JSONObject, sessions: List<ChatSession>, now: Long = System.currentTimeMillis()): JSONObject =
        JSONObject().put("format", "eagle-memory").put("version", 1).put("exported", now)
            .put("facts", BackupSecretValues.array(facts)).put("summaries", BackupSecretValues.objectCopy(summaries))
            .put("sessions", JSONArray(ChatHistoryManager.serialize(masked(sessions))))

    /** Passwords, codes and card numbers typed in a chat never leave the app in the backup. */
    fun masked(sessions: List<ChatSession>): List<ChatSession> = sessions.map { s ->
        s.copy(title = BackupSecretValues.text(s.title), messages = s.messages.map { m ->
            m.copy(content = BackupSecretValues.text(m.content), rawReply = m.rawReply?.let(BackupSecretValues::text),
                verification = m.verification?.let(BackupSecretValues::verification),
                unverifiedLabel = m.unverifiedLabel?.let(BackupSecretValues::text),
                attachment = null) // a phone-local URI or file path cannot be restored on another installation
        })
    }

    fun markdown(facts: List<FactStore.Fact>, sessions: List<ChatSession>): String = buildString {
        appendLine("# Eagle — الذاكرة / Memory\n")
        appendLine("## بطاقة التعريف / Profile")
        facts.filter { it.kind == FactStore.Kind.PROFILE && !it.trashed }.forEach { appendLine("- ${BackupSecretValues.text(it.text)}") }
        appendLine("\n## ما يتذكره / Facts")
        facts.filter { it.kind == FactStore.Kind.FACT && !it.trashed }.forEach { f ->
            appendLine("- ${BackupSecretValues.text(f.text)}" + if (f.history.isEmpty()) "" else "  (سابقاً: " + f.history.joinToString(" ← ") { BackupSecretValues.text(it.text) } + ")")
        }
        appendLine("\n## المحادثات / Conversations (${sessions.size})")
        masked(sessions).forEach { s ->
            appendLine("\n### ${s.title}")
            s.messages.forEach { m -> appendLine((if (m.role == "user") "**أنت:** " else "**Eagle:** ") + m.content.replace("\n", " ")) }
        }
    }

    /** Import preserves messages, not foreign verification (the current source ledger is not in the backup). */
    fun mergeSessions(mine: List<ChatSession>, incoming: List<ChatSession>): List<ChatSession> {
        val byId = mine.associateBy { it.id }.toMutableMap()
        incoming.forEach { saved ->
            val other = saved.copy(messages = saved.messages.map { msg ->
                if (msg.verification == null && msg.unverifiedLabel == null) msg
                else msg.copy(verification = "restored-source-verification-unavailable", unverifiedLabel = null)
            })
            val own = byId[other.id]
            byId[other.id] = if (own == null) other else {
                val messages = (own.messages + other.messages).distinctBy { Triple(it.timestamp, it.role, it.content) }.sortedBy { it.timestamp }
                own.copy(messages = messages, updatedAt = maxOf(own.updatedAt, other.updatedAt))
            }
        }
        return byId.values.sortedByDescending { it.updatedAt }
    }

    /** false = not configured, or local source records cannot safely be exported. */
    suspend fun autoBackup(context: Context): Boolean = storageLock.withLock {
        if (restoreJournal(context).pending()) return@withLock false // never export a partly restored state
        val tree = folder(context) ?: return@withLock false
        DeviceKey.init(context)
        val (key, salt) = backupKey(context) ?: return@withLock false
        val legacy = context.getSharedPreferences("ignacio_minimal_chat", Context.MODE_PRIVATE)
            .getString("messages", "[]")
        publishLocalSnapshot(context.filesDir, legacyHistoryPresent = legacy != null && legacy.trim() != "[]",
            explicit = { explicitMemory(context).snapshotForBackup() }) {
            !DeviceKey.lost && writeVerified(context, tree, key, salt, it)
        }
    }

    /** The bytes we validate are the bytes we export. Do not use normal readers that quarantine
     * damage, fall back to older generations, filter broken rows, or return a stale in-memory view. */
    internal suspend fun publishLocalSnapshot(root: File, legacyHistoryPresent: Boolean = false,
        now: Long = System.currentTimeMillis(), explicit: suspend () -> SovereignMemory.Snapshot,
        publish: (String) -> Boolean): Boolean {
        val json = try {
            val source = MemoryRestoreDestination.snapshotForExport(root, legacyHistoryPresent)
            val facts = JSONArray().apply {
                for (i in 0 until source.facts.length()) put(FactStore.encode(FactStore.decode(source.facts.getJSONObject(i))))
            }
            val projects = JSONArray().apply {
                for (i in 0 until source.projects.length()) put(ProjectStore.encode(ProjectStore.decode(source.projects.getJSONObject(i))))
            }
            build(facts, source.summaries, source.sessions, now)
                .put("version", 2).put(ExplicitMemoryBackup.FIELD, ExplicitMemoryBackup.encode(explicit()))
                .put("projects", BackupSecretValues.array(projects)).toString().also { MemoryRestoreInput.parse(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return false
        }
        return publish(json)
    }

    private fun restoreJournal(context: Context, stages: Int = 4) =
        MemoryRestoreJournal(File(context.filesDir, "memory-restore-progress"), stages)

    fun restorePending(context: Context): Boolean = restoreJournal(context).pending()

    internal inline fun <T> stableLocalMemory(context: Context, fallback: T, block: () -> T): T =
        restoreAccess.localOr({ restorePending(context) }, fallback, block)

    internal fun guardMemoryTool(context: Context, tool: org.ecangi.agent.iaaa.NativeTool) =
        restoreAccess.guardTool(tool) { restorePending(context) }

    /** Restores a backup file into this phone, keeping everything already here. */
    suspend fun restore(context: Context, file: Uri, pass: CharArray? = null): String = storageLock.withLock {
        restoreAccess.exclusive {
            val bytes = context.contentResolver.openInputStream(file)?.use(MemoryBackupSlots::boundedRead) ?: error("cannot read")
            val input = MemoryRestoreInput.parse(openBytes(bytes, pass))
            require(input.explicit == null || MemoryCrypto.isBackup(bytes)) { "Explicit notes require an encrypted Eagle backup" }
            val journal = restoreJournal(context, if (input.explicit == null) 4 else 5)
            journal.nextStage(bytes) // reject a different file before accessing or rotating a store
            if (input.empty) return@exclusive "No memory records to restore."
            DeviceKey.init(context)
            if (DeviceKey.get() == null) throw SecureJson.Damaged(
                if (DeviceKey.lost) "The device key was lost. Use a clean destination profile; no existing stores were replaced."
                else "The device key is unavailable. Unlock the current profile and try again; no existing stores were replaced."
            )
            MemoryRestoreDestination.verify(context.filesDir)
            val explicit = input.explicit?.let { explicitMemory(context).also { memory -> memory.snapshotForBackup() } }
            val summaryStore = DeepMemory.summaries(context)
            val projectStore = org.ecangi.agent.iaaa.projects.ProjectTools.store(context)
            var step = "checkpoint"
            var facts = 0
            var conversations = 0
            var projects = 0
            try {
                val stages = mutableListOf<suspend () -> Unit>(
                    { step = "facts"; facts = DeepMemory.facts(context).mergeFrom(input.facts) },
                    { step = "summaries"; summaryStore.mergeFrom(input.summaries); Unit },
                    { step = "conversations"; val (before, after) = ChatHistoryManager.update(context) { mine -> mergeSessions(mine, input.sessions) }
                        conversations = after - before },
                    { step = "projects"; projects = projectStore.mergeFrom(input.projects) }
                )
                input.explicit?.let { notes -> stages += { step = "explicit notes"; checkNotNull(explicit).mergeBackup(notes) } }
                val resumed = journal.applySuspending(bytes, stages)
                if (resumed) "Restore completed. Counts are not reported for a resumed restore."
                else "facts: $facts, conversations: $conversations, projects: $projects"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw SecureJson.Damaged("Restore did not complete ($step). Select the same backup file to resume. Automatic backup is held while any checkpoint remains.", e)
            }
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

    private fun writeVerified(context: Context, tree: Uri, key: javax.crypto.SecretKey, salt: ByteArray, json: String): Boolean {
        val resolver = context.contentResolver
        val parentId = DocumentsContract.getTreeDocumentId(tree)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val names = MemoryBackupSlots.names(salt)
        val slots = mutableMapOf<String, Uri>()
        val cursor = resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null) ?: return false
        cursor.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1)
                if (name in names) {
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
                    if (slots.put(name, uri) != null) return false
                }
            }
        }
        if (slots.values.toSet().size != slots.size) return false
        fun read(name: String): ByteArray? = slots[name]?.let { uri ->
            val input = resolver.openInputStream(uri) ?: error("backup slot cannot be opened")
            input.use(MemoryBackupSlots::boundedRead)
        }
        return MemoryBackupSlots.save(key, salt, json, ::read) { name, body ->
            val uri = slots[name] ?: DocumentsContract.createDocument(resolver,
                DocumentsContract.buildDocumentUriUsingTree(tree, parentId), "application/octet-stream", name)
                ?: error("cannot create a backup slot")
            check(slots.none { (otherName, otherUri) -> otherName != name && otherUri == uri }) { "backup provider reused a slot" }
            slots[name] = uri
            resolver.openOutputStream(uri, "wt")?.use { it.write(body) } ?: error("cannot write backup slot")
        }
    }
}
