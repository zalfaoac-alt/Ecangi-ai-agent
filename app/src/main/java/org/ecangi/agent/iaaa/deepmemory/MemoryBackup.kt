package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import org.ecangi.agent.iaaa.projects.ProjectStore

/**
 * An encrypted portable copy of facts (including history/trash), session summaries, chat sessions, and projects.
 * No device key, credentials, attachments, app settings, or executable tasks are included. Explicit remembered
 * notes/trash are a separate store and not part of this format. Older v1 JSON and encrypted archives can still open.
 * Each successful write creates a new, verified generation; it does not truncate or remove previous copies.
 */
object MemoryBackup {
    const val JSON_NAME = "Eagle-memory.json"
    const val MD_NAME = "Eagle-memory.md"
    const val SEALED_NAME = "Eagle-memory.eagle"
    private const val PREFS = "deepmemory"
    private const val TREE = "backup_tree"
    private const val SALT = "backup_salt"
    private const val KEY = "backup_key"
    private const val LAST_ATTEMPT = "backup_last_attempt_at"
    private const val AUTO_INTERVAL = 60 * 60_000L

    /** Sets (or changes) the backup passphrase: the derived key is kept on the phone sealed by Android Keystore. */
    @Synchronized fun setPassphrase(context: Context, pass: CharArray): Boolean {
        require(pass.size >= 8) { "at least 8 characters" }
        DeviceKey.init(context)
        val device = DeviceKey.get() ?: return false
        val salt = MemoryCrypto.newSalt()
        val key = MemoryCrypto.passphraseKey(pass, salt)
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(LAST_ATTEMPT)
            .putString(SALT, b64(salt)).putString(KEY, b64(MemoryCrypto.seal(device, key.encoded))).commit()
    }

    fun hasPassphrase(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains(KEY)

    private fun backupKey(context: Context): Pair<javax.crypto.SecretKey, ByteArray>? {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        DeviceKey.init(context)
        val device = DeviceKey.get() ?: return null
        val sealed = p.getString(KEY, null)?.let(::unb64) ?: return null
        val salt = p.getString(SALT, null)?.let(::unb64) ?: return null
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

    @Synchronized fun setFolder(context: Context, tree: Uri) {
        context.contentResolver.takePersistableUriPermission(tree,
            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(TREE, tree.toString()).remove(LAST_ATTEMPT).commit())
    }

    fun build(facts: JSONArray, summaries: JSONObject, sessions: List<ChatSession>, now: Long = System.currentTimeMillis()): JSONObject =
        JSONObject().put("format", "eagle-memory").put("version", 1).put("exported", now)
            .put("facts", facts).put("summaries", summaries).put("sessions", JSONArray(ChatHistoryManager.serialize(masked(sessions))))

    /** Passwords, codes and card numbers typed in a chat never leave the app in the backup. */
    fun masked(sessions: List<ChatSession>): List<ChatSession> = sessions.map { s ->
        s.copy(title = SecretFilter.mask(s.title), messages = s.messages.map { m ->
            m.copy(content = SecretFilter.mask(m.content), rawReply = m.rawReply?.let(SecretFilter::mask),
                verification = m.verification?.takeUnless(SecretFilter::isSecret), attachment = m.attachment?.let(SecretFilter::mask))
        })
    }

    fun markdown(facts: List<FactStore.Fact>, sessions: List<ChatSession>): String = buildString {
        appendLine("# Eagle — الذاكرة / Memory\n")
        appendLine("## بطاقة التعريف / Profile")
        facts.filter { it.kind == FactStore.Kind.PROFILE && !it.trashed }.forEach { appendLine("- ${it.text}") }
        appendLine("\n## ما يتذكره / Facts")
        facts.filter { it.kind == FactStore.Kind.FACT && !it.trashed }.forEach { f ->
            appendLine("- ${f.text}" + if (f.history.isEmpty()) "" else "  (سابقاً: " + f.history.joinToString(" ← ") { it.text } + ")")
        }
        appendLine("\n## المحادثات / Conversations (${sessions.size})")
        sessions.forEach { s ->
            appendLine("\n### ${s.title}")
            s.messages.forEach { m -> appendLine((if (m.role == "user") "**أنت:** " else "**Eagle:** ") + m.content.replace("\n", " ")) }
        }
    }

    /** Joins two histories: no conversation and no message is dropped from either side. */
    fun mergeSessions(mine: List<ChatSession>, incoming: List<ChatSession>): List<ChatSession> {
        val byId = mine.associateBy { it.id }.toMutableMap()
        incoming.forEach { other ->
            val own = byId[other.id]
            byId[other.id] = if (own == null) other else {
                fun key(m: ChatMessage) = Triple(m.timestamp, m.role, m.content)
                val counts = own.messages.groupingBy(::key).eachCount().toMutableMap()
                val novel = other.messages.filter { message ->
                    val k = key(message)
                    val n = counts[k] ?: 0
                    if (n > 0) counts[k] = n - 1
                    n == 0
                }
                // A merge never reverses the local decision to hide or retain this conversation.
                own.copy(messages = (own.messages + novel).sortedBy { it.timestamp },
                    updatedAt = maxOf(own.updatedAt, other.updatedAt))
            }
        }
        return byId.values.sortedByDescending { it.updatedAt }
    }

    /** Automatic snapshots are hourly at most (new generations are not pruned). Save Now passes [force]. */
    @Synchronized fun autoBackup(context: Context, force: Boolean = false): Boolean {
        val tree = folder(context) ?: return false
        if (!hasPassphrase(context)) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong(LAST_ATTEMPT, 0) in 0L until AUTO_INTERVAL) return false
        prefs.edit().putLong(LAST_ATTEMPT, now).apply()
        val result = try { publish(context, SafDirectory(context, tree), now) != null }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { false }
        MemoryDisclosures.shared.report(MemoryDisclosures.Operation.BACKUP, result)
        return result
    }

    /** Same snapshot and publication path used by Backup; tests may supply an isolated destination adapter. */
    internal fun publish(context: Context, folder: MemoryBackupGeneration.Directory, now: Long): String? {
        val (key, salt) = backupKey(context) ?: return null
        val id = UUID.randomUUID()
        val json = StagedMemoryRestore.locked(context) { facts, summaryStore, projectStore ->
            if (DeviceKey.lost || !facts.healthy()) return@locked null
            StagedMemoryRestore.validateSource(context.filesDir)
            val history = File(context.filesDir, "chat_sessions.json")
            val hadHistory = history.exists() || File(history.path + ".bak").exists()
            val sessions = ChatHistoryManager.loadSessions(context)
            val summaries = summaryStore.toJson()
            val projects = projectStore.all()
            if (ChatHistoryManager.unreadable || (hadHistory && !history.exists()) || summaryStore.damaged)
                return@locked null
            MemoryBackupManifest.build(id, now, facts.toJson(), summaries,
                JSONArray(ChatHistoryManager.serialize(masked(sessions))), JSONArray(projects.map(ProjectStore::encode))).toString()
        } ?: return null
        // A newly produced generation must fit a clean restore, not just a provider upload.
        require(MemoryRestoreJournal.portableBackupFits(json.toByteArray(Charsets.UTF_8).size)) {
            "Backup exceeds the clean restore size limit; earlier copies were not changed."
        }
        val sealed = seal(key, salt, json)
        val reopened = String(MemoryCrypto.openBackup(key, sealed), Charsets.UTF_8)
        check(reopened == json) { "backup did not reopen" }
        MemoryBackupManifest.read(reopened, encrypted = true)
        return MemoryBackupGeneration.publish(folder, id, now, sealed)
    }

    /** Restores an explicitly selected generation, merging with the data already on this phone. */
    @Synchronized fun restore(context: Context, file: Uri, pass: CharArray? = null): String {
        val bytes = context.contentResolver.openInputStream(file)?.use { MemoryBackupGeneration.readBounded(it) } ?: error("cannot read")
        val root = MemoryBackupManifest.read(openBytes(bytes, pass), MemoryCrypto.isBackup(bytes))
        val incomingFacts = root.optJSONArray("facts") ?: JSONArray()
        val incomingProjects = root.optJSONArray("projects") ?: JSONArray()
        val incomingSummaries = root.optJSONObject("summaries") ?: JSONObject()
        val incomingSessions = masked(ChatHistoryManager.deserialize(root.optJSONArray("sessions")?.toString() ?: "[]"))
        // Parse all selected sections before a first destination write. Legacy partial exports retain their scope.
        for (i in 0 until incomingFacts.length()) FactStore.decode(incomingFacts.getJSONObject(i))
        for (i in 0 until incomingProjects.length()) StagedMemoryRestore.checkedProject(incomingProjects.getJSONObject(i))
        incomingSummaries.keys().forEach { key ->
            val summary = incomingSummaries.getJSONObject(key)
            require(summary.getInt("covered") >= 0)
            summary.getString("text")
        }
        return StagedMemoryRestore.restore(context, incomingFacts, incomingSummaries, incomingSessions, incomingProjects)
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

    private class SafDirectory(context: Context, private val tree: Uri) : MemoryBackupGeneration.Directory {
        private val resolver = context.contentResolver
        private val parent = DocumentsContract.getTreeDocumentId(tree)
        private fun uri(id: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)

        override fun documents(): List<MemoryBackupGeneration.Document> = resolver.query(
            DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent),
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null)?.use { rows ->
                buildList { while (rows.moveToNext()) add(MemoryBackupGeneration.Document(rows.getString(0), rows.getString(1))) }
            } ?: error("cannot inspect backup folder")

        override fun create(name: String): String = DocumentsContract.getDocumentId(
            DocumentsContract.createDocument(resolver, uri(parent), "application/octet-stream", name)
                ?: error("cannot create backup document"))
        override fun write(id: String, bytes: ByteArray) {
            resolver.openOutputStream(uri(id), "wt")?.use { it.write(bytes) } ?: error("cannot write backup document")
        }
        override fun read(id: String, limit: Int): ByteArray = resolver.openInputStream(uri(id))
            ?.use { MemoryBackupGeneration.readBounded(it, limit) } ?: error("cannot reopen backup document")
        override fun rename(id: String, name: String): String = DocumentsContract.getDocumentId(
            DocumentsContract.renameDocument(resolver, uri(id), name)
                ?: error("storage does not support a verified backup publication"))
        override fun remove(id: String) { DocumentsContract.deleteDocument(resolver, uri(id)) }
    }
}
