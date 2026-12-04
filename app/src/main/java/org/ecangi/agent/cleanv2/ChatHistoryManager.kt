package org.ecangi.agent.cleanv2

import android.content.Context
import android.util.AtomicFile
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.StorageRecovery
import org.ecangi.agent.iaaa.deepmemory.MemoryDisclosures
import org.ecangi.agent.iaaa.deepmemory.MemoryRestoreJournal
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.deepmemory.MemoryDisclosures.Operation.HISTORY
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.UUID

data class ChatSession(
    val id: String,
    val title: String,
    val messages: List<ChatMessage>,
    val updatedAt: Long,
    /** In the owner's chat trash: hidden from the list, never deleted, restorable. */
    val trashed: Boolean = false
)

object ChatHistoryManager {
    private const val FILE_NAME = "chat_sessions.json"
    internal const val TURN_SAVE = "turn-save"
    internal const val USER_EDIT = "user-edit"
    private const val STORE_UPDATE = "store-update"
    /** AtomicFile.openRead deletes an unfinished ".new" file, so a background read (memory search, backup)
     *  must never run while the chat screen is writing: both go through this lock. */
    private val fileLock = Any()
    internal fun <T> lockedForRestore(block: () -> T): T = synchronized(fileLock) { block() }

    internal fun titleFor(messages: List<ChatMessage>): String {
        val first = messages.firstOrNull { it.role == "user" }?.content?.trim().orEmpty()
        if (first.isEmpty()) return "محادثة جديدة"
        return first.take(30) + if (first.length > 30) "..." else ""
    }

    internal fun upsert(sessions: List<ChatSession>, session: ChatSession): List<ChatSession> =
        (sessions.filterNot { it.id == session.id } + session).sortedByDescending { it.updatedAt }

    internal fun serialize(sessions: List<ChatSession>): String = JSONArray().apply {
        sessions.forEach { session ->
            val messages = JSONArray().apply {
                session.messages.forEach { msg ->
                    put(JSONObject().put("role", msg.role).put("content", msg.content)
                        .put("timestamp", msg.timestamp)
                        .apply {
                            msg.verification?.let { put("verification", it) }
                            msg.rawReply?.let { put("rawReply", it) }
                            msg.unverifiedLabel?.let { put("unverifiedLabel", it) }
                            msg.attachment?.let { put("attachment", it) }
                        })
                }
            }
            put(JSONObject().put("id", session.id).put("title", session.title)
                .put("messages", messages).put("updatedAt", session.updatedAt).put("trashed", session.trashed))
        }
    }.toString()

    internal fun deserialize(raw: String): List<ChatSession> {
        val arr = JSONArray(raw)
        return (0 until arr.length()).map { index ->
            val row = arr.getJSONObject(index)
            val items = row.getJSONArray("messages")
            val messages = (0 until items.length()).map { i ->
                val msg = items.getJSONObject(i)
                ChatMessage(msg.getString("role"), msg.getString("content"),
                    msg.optLong("timestamp", System.currentTimeMillis()),
                    if (msg.isNull("verification")) null else msg.getString("verification"),
                    if (msg.isNull("rawReply")) null else msg.getString("rawReply"),
                    if (msg.isNull("unverifiedLabel")) null else msg.getString("unverifiedLabel"),
                    if (msg.isNull("attachment")) null else msg.getString("attachment"))
            }.filter { it.role == "user" || it.role == "assistant" }
            ChatSession(row.getString("id"), row.getString("title"),
                messages, row.optLong("updatedAt", System.currentTimeMillis()), row.optBoolean("trashed"))
        }.sortedByDescending { it.updatedAt }
    }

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

    /** The history exists but cannot be opened right now (memory key unavailable): nothing may overwrite it. */
    @Volatile var unreadable = false
    /** The last save could not be sealed (the phone's key unavailable): shown on the memory screen. */
    @Volatile var unwritable = false
        private set

    private fun loadLocked(context: Context, strictStage: Boolean = false): List<ChatSession> {
        try {
            MemoryRestoreJournal.requireNoPending(context.filesDir)
        } catch (e: SecureJson.Damaged) {
            if (strictStage) throw e
            unreadable = true
            return emptyList()
        }
        org.ecangi.agent.iaaa.deepmemory.DeviceKey.init(context)
        unreadable = false
        val file = File(context.filesDir, FILE_NAME)
        val store = AtomicFile(file)
        if (file.exists() || File(file.path + ".bak").exists()) {
            return try {
                // Sealed with the phone's key (older plain files are read once and sealed on the next save).
                deserialize(org.ecangi.agent.iaaa.deepmemory.SecureJson.decode(store.openRead().use { it.readBytes() })).also { unreadable = false }
            } catch (e: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) {
                if (strictStage) throw e
                val key = org.ecangi.agent.iaaa.deepmemory.DeviceKey
                if (key.lost || key.get() == null) unreadable = true   // key missing right now: keep the file as it is, retry later
                else if (StorageRecovery.moveAside(file, "The chat history file") == null) unreadable = true   // could not set aside: never overwrite
                else org.ecangi.agent.iaaa.deepmemory.SecureJson.setAside = file.name
                emptyList()
            } catch (e: Exception) {
                if (strictStage) throw SecureJson.Damaged("Could not open staged history.", e)
                // Never crash on every launch and never overwrite: keep the damaged file, start fresh.
                if (StorageRecovery.moveAside(file, "The chat history file") == null) unreadable = true
                emptyList()
            }
        }
        if (strictStage) return emptyList()
        val legacy = migrateLegacy(context)
        // Once the old single chat is safely sealed in the new file, its plain-text copy is removed.
        if (legacy.isNotEmpty() && saveLocked(context, legacy))
            context.getSharedPreferences("ignacio_minimal_chat", Context.MODE_PRIVATE).edit().remove("messages").apply()
        return legacy
    }

    /** Writes the screen's sessions; any session saved meanwhile by someone else (voice commands) is kept, never dropped. */
    fun saveSessions(context: Context, sessions: List<ChatSession>) = synchronized(fileLock) {
        runCatching { saveLocked(context, merge(sessions, loadLocked(context))) }.getOrDefault(false)
            .also { MemoryDisclosures.shared.report(HISTORY, it, TURN_SAVE) }
    }

    /** Newer wins; on equal clocks retain the saved title/trash and carry only novel message occurrences. */
    fun merge(mine: List<ChatSession>, onDisk: List<ChatSession>): List<ChatSession> {
        val disk = onDisk.associateBy { it.id }
        val kept = mine.map { m ->
            val d = disk[m.id]
            when {
                d == null || d.updatedAt < m.updatedAt -> m
                d.updatedAt > m.updatedAt -> d
                else -> {
                    val remaining = d.messages.groupingBy { it }.eachCount().toMutableMap()
                    val extra = m.messages.filter { message ->
                        val count = remaining[message] ?: 0
                        if (count > 0) remaining[message] = count - 1
                        count == 0
                    }
                    d.copy(messages = if (extra.isEmpty()) d.messages else (d.messages + extra).sortedBy { it.timestamp })
                }
            }
        }
        return kept + onDisk.filter { d -> mine.none { it.id == d.id } }
    }

    /** Read, change and write as one step (used by restore), so no save from the screen slips in between. */
    fun update(context: Context, change: (List<ChatSession>) -> List<ChatSession>): Pair<Int, Int> =
        update(context, STORE_UPDATE, change)

    internal fun updateUserEdit(context: Context, change: (List<ChatSession>) -> List<ChatSession>) =
        update(context, USER_EDIT, change)

    private fun update(context: Context, noticeKey: String, change: (List<ChatSession>) -> List<ChatSession>): Pair<Int, Int> = synchronized(fileLock) {
        runCatching {
            val before = loadLocked(context)
            if (unreadable) throw org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged("chat history cannot be opened right now")
            val after = change(before)
            if (!saveLocked(context, after)) throw org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged("chat history cannot be written right now")
            before.size to after.size
        }.onSuccess { MemoryDisclosures.shared.report(HISTORY, true, noticeKey) }
            .onFailure { MemoryDisclosures.shared.report(HISTORY, false, noticeKey) }.getOrThrow()
    }

    internal fun stageRestore(context: Context, incoming: List<ChatSession>): Pair<Int, Int> = synchronized(fileLock) {
        val previousRead = unreadable
        val previousWrite = unwritable
        try {
            val prior = loadLocked(context, strictStage = true)
            val desired = org.ecangi.agent.iaaa.deepmemory.MemoryBackup.mergeSessions(prior, incoming)
            if (prior == desired) return@synchronized prior.size to prior.size
            if (!saveLocked(context, desired) || loadLocked(context, strictStage = true) != desired)
                throw SecureJson.Damaged("Could not verify staged chat history.")
            prior.size to desired.size
        } finally {
            unreadable = previousRead
            unwritable = previousWrite
        }
    }

    /** Compare complete sealed bytes after publication, without allocating another copy of the history. */
    internal fun matchesPublished(expected: ByteArray, readBack: InputStream): Boolean {
        val buffer = ByteArray(8192)
        var offset = 0
        while (offset < expected.size) {
            val count = readBack.read(buffer, 0, minOf(buffer.size, expected.size - offset))
            if (count <= 0) return false
            for (i in 0 until count) if (expected[offset + i] != buffer[i]) return false
            offset += count
        }
        return readBack.read() == -1
    }

    /** false = save could not be confirmed; update() reports it, never a silent success. */
    private fun saveLocked(context: Context, sessions: List<ChatSession>): Boolean {
        // History unreadable right now (key unavailable): chatting goes on, but nothing is written over the file.
        if (unreadable) { unwritable = true; return false }
        val store = AtomicFile(File(context.filesDir, FILE_NAME))
        // No key right now: nothing is written (never plain text); the chats stay on screen and are saved next time.
        val payload = try { org.ecangi.agent.iaaa.deepmemory.SecureJson.encode(serialize(sessions)) }
            catch (e: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) { unwritable = true; return false }
        var output: java.io.FileOutputStream? = null
        try {
            output = store.startWrite()
            output.write(payload)
            store.finishWrite(output)
            output = null
            val verified = store.openRead().use { matchesPublished(payload, it) }
            unwritable = !verified
            return verified
        } catch (e: Exception) {
            unwritable = true
            if (output != null) store.failWrite(output)
            throw e
        }
    }
}
