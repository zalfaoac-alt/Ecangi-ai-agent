package org.ecangi.agent.cleanv2

import android.content.Context
import android.util.AtomicFile
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.StorageRecovery
import org.ecangi.agent.iaaa.deepmemory.KeyRefused
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class ChatSession(
    val id: String,
    val title: String,
    val messages: List<ChatMessage>,
    val updatedAt: Long,
    /** In the owner's chat trash: hidden from the list, restorable until he deletes it for good. */
    val trashed: Boolean = false,
    /** Monotonic revision of the last committed owner decision, independent of message time. */
    val trashRevision: Long = 0,
    /** Kept at the top of the list. */
    val pinned: Boolean = false,
    /** Out of the main list but not in the trash; still searchable and restorable. */
    val archived: Boolean = false,
    /** The project he put this chat in; empty means none. */
    val project: String = "",
    /** Earlier versions of messages he edited, with the answers they had. */
    val branches: List<ChatBranch> = emptyList()
) {
    /** What is on screen and every version he left behind. */
    val everyMessage: List<ChatMessage> get() = messages + branches.flatMap { it.messages }
}

object ChatHistoryManager {
    private const val FILE_NAME = "chat_sessions.json"
    /** AtomicFile.openRead deletes an unfinished ".new" file, so a background read (memory search, backup)
     *  must never run while the chat screen is writing: both go through this lock. */
    private val fileLock = Any()

    internal fun startupSession(sessions: List<ChatSession>): ChatSession? =
        sessions.firstOrNull { !it.trashed && !it.archived }

    /** The chat shown before a restart if still saved, else the startup chat; a temporary one stays blank. */
    internal fun resumeSession(sessions: List<ChatSession>, savedId: String,
        temporaryId: String? = null): ChatSession? =
        if (savedId == temporaryId) null
        else sessions.firstOrNull { it.id == savedId && !it.trashed } ?: startupSession(sessions)

    internal fun titleFor(messages: List<ChatMessage>): String {
        val first = messages.firstOrNull { it.role == "user" }
        return ChatTitle.of(first?.content.orEmpty(), first?.attachment).ifEmpty { tr("محادثة جديدة") }
    }

    internal fun upsert(sessions: List<ChatSession>, session: ChatSession): List<ChatSession> =
        (sessions.filterNot { it.id == session.id } + session).sortedByDescending { it.updatedAt }

    internal fun serialize(sessions: List<ChatSession>): String = JSONArray().apply {
        sessions.forEach { session ->
            put(JSONObject().put("id", session.id).put("title", session.title)
                .put("messages", written(session.messages)).put("updatedAt", session.updatedAt).put(
                    "trashed", session.trashed)
                .put("trashRevision", session.trashRevision)
                .put("pinned", session.pinned).put("archived", session.archived)
                .put("project", session.project)
                .apply { if (session.branches.isNotEmpty()) put("branches", branches(session.branches)) })
        }
    }.toString()

    private fun branches(all: List<ChatBranch>) = JSONArray().apply {
        all.forEach { put(JSONObject().put("after", it.after).put("messages", written(it.messages))) }
    }

    private fun written(messages: List<ChatMessage>) = JSONArray().apply {
        messages.forEach { msg ->
            put(JSONObject().put("role", msg.role).put("content", msg.content)
                .put("timestamp", msg.timestamp)
                .apply {
                    msg.verification?.let { put("verification", it) }
                    msg.rawReply?.let { put("rawReply", it) }
                    msg.unverifiedLabel?.let { put("unverifiedLabel", it) }
                    msg.attachment?.let { put("attachment", it) }
                    if (msg.moreAttachments.isNotEmpty()) put("moreAttachments", JSONArray(msg.moreAttachments))
                    if (msg.outputs.isNotEmpty()) put("outputs", JSONArray(msg.outputs))
                    if (msg.localConnectorResult) put("localConnectorResult", true)
                    msg.achievedLevel?.let { put("achievedLevel", it) }
                    msg.research?.let { put("research", it) }
                    msg.progress?.let { put("progress", it) }
                })
        }
    }

    private fun names(message: JSONObject, key: String): List<String> =
        message.optJSONArray(key)?.let { all -> (0 until all.length()).map { all.getString(it) } }.orEmpty()

    internal fun deserialize(raw: String): List<ChatSession> {
        val arr = JSONArray(raw)
        return (0 until arr.length()).map { index ->
            val row = arr.getJSONObject(index)
            ChatSession(row.getString("id"), row.getString("title"),
                read(row.getJSONArray("messages")), row.optLong("updatedAt", System.currentTimeMillis()),
                    row.optBoolean("trashed"),
                row.optLong("trashRevision", 0).coerceAtLeast(0),
                row.optBoolean("pinned"), row.optBoolean("archived"), row.optString("project").trim(),
                row.optJSONArray("branches")?.let { all -> (0 until all.length()).map { all.getJSONObject(it) }
                    .map { ChatBranch(it.optLong("after"), read(it.getJSONArray("messages"))) } }.orEmpty())
        }.sortedByDescending { it.updatedAt }
    }

    private fun read(items: JSONArray): List<ChatMessage> = (0 until items.length()).map { i ->
        val msg = items.getJSONObject(i)
        ChatMessage(msg.getString("role"), msg.getString("content"),
            msg.optLong("timestamp", System.currentTimeMillis()),
            if (msg.isNull("verification")) null else msg.getString("verification"),
            if (msg.isNull("rawReply")) null else msg.getString("rawReply"),
            if (msg.isNull("unverifiedLabel")) null else msg.getString("unverifiedLabel"),
            if (msg.isNull("attachment")) null else msg.getString("attachment"),
            names(msg, "outputs"),
            msg.optBoolean("localConnectorResult"),
            msg.optString("achievedLevel").takeIf { it in setOf("fast", "deep", "fallback-model") },
            names(msg, "moreAttachments"), if (msg.isNull("research")) null else msg.getString("research"),
            if (msg.isNull("progress")) null else msg.getString("progress"))
    }.filter { it.role == "user" || it.role == "assistant" }

    /** Reads the prior single-chat storage (removed only after it is saved sealed, see loadLocked). */
    private fun migrateLegacy(context: Context): List<ChatSession> {
        val raw = context.getSharedPreferences("ignacio_minimal_chat", Context.MODE_PRIVATE)
            .getString("messages", "[]") ?: "[]"
        val arr = JSONArray(raw)
        val messages = (0 until arr.length()).map { index ->
            val row = arr.getJSONObject(index)
            ChatMessage(row.getString("role"), row.getString("content"),
                row.optLong("timestamp", System.currentTimeMillis()))
        }.filter { it.role == "user" || it.role == "assistant" }
        if (messages.isEmpty()) return emptyList()
        val now = System.currentTimeMillis()
        return listOf(ChatSession(UUID.randomUUID().toString(),
            titleFor(messages), messages, now))
    }

    fun loadSessions(context: Context): List<ChatSession> = synchronized(fileLock) { loadLocked(context) }

    /** An unavailable history must not look like an empty list to a project access check. */
    internal fun scopeSnapshot(context: Context): List<ChatSession>? = synchronized(fileLock) {
        loadLocked(context).takeUnless { unreadable }
    }

    /** The history exists but cannot be opened right now (memory key unavailable): nothing may overwrite it. */
    @Volatile var unreadable = false
    /** The last save could not be sealed (the phone's key unavailable): shown on the memory screen. */
    @Volatile var unwritable = false
        private set

    private fun loadLocked(context: Context): List<ChatSession> {
        org.ecangi.agent.iaaa.deepmemory.DeviceKey.init(context)
        unreadable = false
        val file = File(context.filesDir, FILE_NAME)
        // Unified vault: the stored record wins; old files are only read until they are migrated.
        // C1: a lost or unavailable record is "unreadable" (shown, never saved over), not an empty history.
        val stored = try { org.ecangi.agent.iaaa.deepmemory.SecureJson.storedBytes(file) }
            catch (e: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) { unreadable = true; return emptyList() }
        stored?.let { sealed ->
            return try {
                deserialize(org.ecangi.agent.iaaa.deepmemory.SecureJson.decode(sealed))
            } catch (e: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) {
                val key = org.ecangi.agent.iaaa.deepmemory.DeviceKey
                if (e !is KeyRefused && !key.lost &&
                    key.get() != null) org.ecangi.agent.iaaa.deepmemory.SecureJson.setAsideStored(file)
                unreadable = true   // key missing (retry later) or kept aside for the owner: never an empty history
                emptyList()
            } catch (e: Exception) {
                // never crash on every launch and never overwrite
                org.ecangi.agent.iaaa.deepmemory.SecureJson.setAsideStored(file)
                unreadable = true
                emptyList()
            }
        }
        val store = AtomicFile(file)
        if (org.ecangi.agent.iaaa.deepmemory.SecureJson.legacyReadable(file) &&
            (file.exists() || File(file.path + ".bak").exists())) {
            return try {
                // Sealed with the phone's key (older plain files are read once and sealed on the next save).
                deserialize(org.ecangi.agent.iaaa.deepmemory.SecureJson.decode(store.openRead().use { it.readBytes() }))
                    .also { unreadable = false }
            } catch (e: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) {
                val key = org.ecangi.agent.iaaa.deepmemory.DeviceKey
                // key missing right now: keep the file as it is, retry later
                if (e is KeyRefused || key.lost || key.get() == null) unreadable = true
                else if (StorageRecovery.moveAside(file, tr("ملف المحادثات")) == null) unreadable = true   // could not set aside: never overwrite
                else org.ecangi.agent.iaaa.deepmemory.SecureJson.setAside = file.name
                emptyList()
            } catch (e: Exception) {
                // Never crash on every launch and never overwrite: keep the damaged file, start fresh.
                if (StorageRecovery.moveAside(file, tr("ملف المحادثات")) == null) unreadable = true
                emptyList()
            }
        }
        val legacy = migrateLegacy(context)
        // Once the old single chat is safely sealed in the new file, its plain-text copy is removed.
        if (legacy.isNotEmpty() && saveLocked(context, legacy))
            context.getSharedPreferences("ignacio_minimal_chat", Context.MODE_PRIVATE).edit().remove("messages").apply()
        return legacy
    }

    /**
     * Writes the screen's sessions; any session saved meanwhile by someone else (voice commands) is kept, never
     * dropped.
     */
    fun saveSessions(context: Context, sessions: List<ChatSession>) = synchronized(fileLock) {
        saveLocked(context, merge(sessions, loadLocked(context), deleted))
    }.also { saved -> if (saved) runCatching { org.ecangi.agent.iaaa.promises.CommitmentWorker.news(context) } }

    /** Deleted for good since Eagle opened: an older copy still on some screen never writes them back. */
    private val deleted: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Removes chats that are in the trash; see [ChatDeletion], which also removes what was made out of them. */
    internal fun deleteForGood(context: Context, shown: List<ChatSession>): List<ChatSession>? = synchronized(
        fileLock) {
        ChatDeletion.commit(shown, { loadLocked(context) }, { saveLocked(context, it) })?.takeUnless { unreadable }
            ?.onEach { deleted += it.id }
    }

    /**
     * Ordinary screen saves may update messages, never change an existing stored trash decision. A chat in [gone] that
     * is no longer stored was deleted for good and stays out.
     */
    fun merge(mine: List<ChatSession>, onDisk: List<ChatSession>, gone: Set<String> = emptySet()): List<ChatSession> {
        val disk = onDisk.associateBy { it.id }
        val kept = mine.filterNot { it.id in gone && it.id !in disk }.map { m ->
            val stored = disk[m.id]
            when {
                stored == null -> m
                stored.updatedAt > m.updatedAt -> stored
                // The screen carries a possibly old metadata snapshot. Only explicit history edits change
                // these fields; a newer message is not a new owner decision about title or project.
                else -> m.copy(title = stored.title, project = stored.project, pinned = stored.pinned,
                    archived = stored.archived, trashed = stored.trashed, trashRevision = stored.trashRevision)
            }
        }
        return kept + onDisk.filter { d -> mine.none { it.id == d.id } }
    }

    /** An explicit owner decision, serialized against all normal/chat/voice saves. */
    fun setTrashed(context: Context, shown: ChatSession, trashed: Boolean): ChatSession? = synchronized(fileLock) {
        commitTrashDecision(shown, trashed, { loadLocked(context) }, { saveLocked(context, it) })
    }

    internal fun commitTrashDecision(shown: ChatSession, trashed: Boolean, read: () -> List<ChatSession>,
        write: (List<ChatSession>) -> Boolean): ChatSession? {
        val before = read()
        val old = before.firstOrNull { it.id == shown.id } ?: return null
        // A stale dialog (including trash → restore → trash) cannot silently reverse a newer decision.
        if (old.trashed != shown.trashed || old.trashRevision != shown.trashRevision) return null
        if (old.trashed == trashed) return old
        if (old.trashRevision == Long.MAX_VALUE) return null
        val decided = old.copy(trashed = trashed, trashRevision = old.trashRevision + 1)
        if (!write(before.map { if (it.id == old.id) decided else it })) return null
        return read().singleOrNull { it.id == decided.id && it.trashed == trashed &&
            it.trashRevision == decided.trashRevision }
    }

    /** Read, change and write as one step (used by restore), so no save from the screen slips in between. */
    fun update(context: Context, change: (List<ChatSession>) -> List<ChatSession>): Pair<Int, Int> =
        synchronized(fileLock) {
        val before = loadLocked(context)
        val after = change(before)
        if (!saveLocked(context, after)) throw org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged(
            "chat history cannot be opened right now")
        before.size to after.size
    }

    /** false = not written (history unreadable right now); update() reports it, never a silent success. */
    private fun saveLocked(context: Context, sessions: List<ChatSession>): Boolean {
        // History unreadable right now (key unavailable): chatting goes on, but nothing is written over the file.
        // Never re-read here: the caller merged against what it read, and a later successful read would be overwritten.
        if (unreadable) return false
        val store = AtomicFile(File(context.filesDir, FILE_NAME))
        // No key right now: nothing is written (never plain text); the chats stay on screen and are saved next time.
        val payload = try { org.ecangi.agent.iaaa.deepmemory.SecureJson.encode(serialize(sessions)) }
            catch (e: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) { unwritable = true; return false }
        unwritable = false
        try {
            if (org.ecangi.agent.iaaa.deepmemory.SecureJson.storeSealed(File(context.filesDir, FILE_NAME), payload)) return true   // unified vault
        } catch (_: Exception) { unwritable = true; return false }   // refused, or a full phone: the stored chats stay as they were
        var output: java.io.FileOutputStream? = null
        try {
            output = store.startWrite()
            output.write(payload)
            store.finishWrite(output)
            return true
        } catch (e: Exception) {
            if (output != null) store.failWrite(output)
            unwritable = true
            return false
        }
    }
}
