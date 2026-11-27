package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.json.JSONArray
import org.json.JSONObject

/**
 * The owner's own copy of everything Eagle remembers: conversations, facts (with their history) and summaries.
 * Written after every answer into a folder he chooses (Documents/Eagle, or a Google Drive folder), as
 * Eagle-memory.json (for restoring on a new phone) and Eagle-memory.md (to read). Keys are never included.
 */
object MemoryBackup {
    const val JSON_NAME = "Eagle-memory.json"
    const val MD_NAME = "Eagle-memory.md"
    private const val PREFS = "deepmemory"
    private const val TREE = "backup_tree"

    fun folder(context: Context): Uri? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(TREE, null)?.let(Uri::parse)

    fun setFolder(context: Context, tree: Uri) {
        context.contentResolver.takePersistableUriPermission(tree,
            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(TREE, tree.toString()).apply()
    }

    fun build(facts: JSONArray, summaries: JSONObject, sessions: List<ChatSession>, now: Long = System.currentTimeMillis()): JSONObject =
        JSONObject().put("format", "eagle-memory").put("version", 1).put("exported", now)
            .put("facts", facts).put("summaries", summaries).put("sessions", JSONArray(ChatHistoryManager.serialize(masked(sessions))))

    /** Passwords, codes and card numbers typed in a chat never leave the app in the backup. */
    fun masked(sessions: List<ChatSession>): List<ChatSession> = sessions.map { s ->
        s.copy(messages = s.messages.map { m -> m.copy(content = SecretFilter.mask(m.content), rawReply = m.rawReply?.let(SecretFilter::mask)) })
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
                val messages = (own.messages + other.messages).distinctBy { Triple(it.timestamp, it.role, it.content) }.sortedBy { it.timestamp }
                own.copy(messages = messages, updatedAt = maxOf(own.updatedAt, other.updatedAt))
            }
        }
        return byId.values.sortedByDescending { it.updatedAt }
    }

    fun autoBackup(context: Context): Boolean {
        val tree = folder(context) ?: return false
        val facts = DeepMemory.facts(context)
        val sessions = ChatHistoryManager.loadSessions(context)
        write(context, tree, JSON_NAME, "application/json", build(facts.toJson(), DeepMemory.summaries(context).toJson(), sessions).toString(1))
        write(context, tree, MD_NAME, "text/markdown", markdown(facts.all(includeTrashed = true), masked(sessions)))
        return true
    }

    /** Restores a backup file into this phone, keeping everything already here. Returns what was added. */
    fun restore(context: Context, file: Uri): String {
        val text = context.contentResolver.openInputStream(file)?.bufferedReader()?.use { it.readText() } ?: error("cannot read")
        val root = JSONObject(text)
        require(root.optString("format") == "eagle-memory") { "not an Eagle memory file" }
        val facts = DeepMemory.facts(context).mergeFrom(root.optJSONArray("facts") ?: JSONArray())
        DeepMemory.summaries(context).mergeFrom(root.optJSONObject("summaries") ?: JSONObject())
        val incoming = ChatHistoryManager.deserialize(root.optJSONArray("sessions")?.toString() ?: "[]")
        val (before, after) = ChatHistoryManager.update(context) { mine -> mergeSessions(mine, incoming) }
        return "facts: $facts, conversations: ${after - before}"
    }

    private fun write(context: Context, tree: Uri, name: String, mime: String, body: String) {
        val resolver = context.contentResolver
        val parentId = DocumentsContract.getTreeDocumentId(tree)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        var target: Uri? = null
        resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null)?.use { c ->
            while (c.moveToNext()) if (c.getString(1) == name) { target = DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)); break }
        }
        val uri = target ?: DocumentsContract.createDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, parentId), mime, name)
            ?: error("cannot create $name")
        resolver.openOutputStream(uri, "wt")?.use { it.write(body.toByteArray(Charsets.UTF_8)) } ?: error("cannot write $name")
    }
}
