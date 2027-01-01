package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * The card of every topic he talks about with Eagle: what he wants, what is established, what was decided, what he
 * corrected, what is still open and what was tried and failed. The mind keeps it after each exchange ([TurnNotes]); he
 * sees it and edits it. Each line says from which chat and which message it came. A line he wrote or edited is his: the
 * mind never changes it. Deleting a chat takes its lines away.
 */
class ThreadLedger(private val file: File) {
    enum class Kind { GOAL, SETTLED, DECISION, CORRECTION, OPEN, FAILED }

    /** [chat] and [message]: where it came from (the id of the chat, the time of his message); both empty when he wrote it here. */
    data class Line(val id: String, val kind: Kind, val text: String, val chat: String = "", val message: Long = 0,
                    val at: Long = 0, val his: Boolean = false, val done: Boolean = false, val was: List<String> = emptyList())

    data class Card(val id: String, val title: String, val project: String, val updated: Long, val lines: List<Line>,
                    /** When each chat last touched this topic. */ val chats: Map<String, Long> = emptyMap()) {
        /** The same card without what came from a chat that is not in [live] (deleted, or in the trash). */
        fun within(live: Set<String>): Card = copy(lines = lines.filter { it.chat.isEmpty() || it.chat in live },
            chats = chats.filterKeys { it in live })
    }

    /** What the mind noted about one exchange. [topic] = the id of a card, or null for a new topic. */
    data class Note(val topic: String?, val title: String, val add: List<Pair<Kind, String>> = emptyList(),
                    val change: Map<String, String> = emptyMap(), val settle: Set<String> = emptySet())

    private val lock = org.ecangi.agent.iaaa.StorageRecovery.lockOf(file)

    /** Throws when the cards cannot be read: they are never shown as empty by mistake. */
    fun all(): List<Card> = synchronized(lock) {
        var out = emptyList<Card>()
        SecureJson.read(file) { out = decode(JSONArray(it)) }
        out
    }

    private fun write(cards: List<Card>) = SecureJson.write(file, encode(cards).toString())

    private fun edit(id: String, now: Long, change: (Card) -> Card): Boolean = synchronized(lock) {
        val cards = all()
        if (cards.none { it.id == id }) return false
        write(cards.map { if (it.id == id) change(it).copy(updated = now) else it })
        true
    }

    /** The cards a chat may see: those of its own project, or those outside projects. null = every card. */
    fun visible(project: String?): List<Card> = all().filter { project == null || it.project == project }

    /** Keeps one note of the mind. Returns the card, or null when there was nothing to keep. */
    fun keep(note: Note, project: String, chat: String, message: Long, now: Long = System.currentTimeMillis()): Card? = synchronized(lock) {
        val cards = all()
        val old = cards.firstOrNull { it.id == note.topic && it.project == project }
        val title = clean(note.title)
        val new = note.add.mapNotNull { (kind, text) -> clean(text).takeIf { it.isNotEmpty() }?.let { kind to it } }
        if (old == null && (title.isEmpty() || new.isEmpty())) return null
        val before = old ?: Card(UUID.randomUUID().toString(), title, project, now, emptyList())
        val kept = before.lines.map { line ->
            val text = note.change[line.id]?.let(::clean).orEmpty()
            when {
                line.his -> line
                line.id in note.settle -> line.copy(done = true)
                text.isNotEmpty() && text != line.text -> line.copy(text = text, was = line.was + line.text, chat = chat, message = message, at = now)
                else -> line
            }
        }
        val known = kept.mapTo(HashSet()) { it.kind to FactStore.norm(it.text) }
        val lines = kept + new.filter { (kind, text) -> known.add(kind to FactStore.norm(text)) }
            .map { (kind, text) -> Line(UUID.randomUUID().toString(), kind, text, chat, message, now) }
        val card = before.copy(lines = lines, updated = now, chats = before.chats + (chat to now))
        write(cards.filterNot { it.id == card.id } + card)
        card
    }

    // ---- What he does with the cards himself.

    fun rename(card: String, title: String, now: Long = System.currentTimeMillis()): Boolean =
        clean(title).let { it.isNotEmpty() && edit(card, now) { c -> c.copy(title = it) } }

    fun write(card: String, line: String?, kind: Kind, text: String, now: Long = System.currentTimeMillis()): Boolean {
        val words = clean(text)
        if (words.isEmpty()) return false
        return edit(card, now) { c ->
            if (line == null) c.copy(lines = c.lines + Line(UUID.randomUUID().toString(), kind, words, at = now, his = true))
            else c.copy(lines = c.lines.map { if (it.id != line) it else
                it.copy(text = words, was = it.was + it.text, his = true, at = now) })
        }
    }

    fun settle(card: String, line: String, done: Boolean, now: Long = System.currentTimeMillis()): Boolean =
        edit(card, now) { c -> c.copy(lines = c.lines.map { if (it.id == line) it.copy(done = done) else it }) }

    fun drop(card: String, line: String, now: Long = System.currentTimeMillis()): Boolean =
        edit(card, now) { c -> c.copy(lines = c.lines.filterNot { it.id == line }) }

    fun delete(card: String): Boolean = synchronized(lock) {
        val cards = all()
        cards.any { it.id == card }.also { if (it) write(cards.filterNot { c -> c.id == card }) }
    }

    /** Only what came from a chat in [live] stays, with what he wrote here himself; a card left without lines goes. */
    private fun only(keep: (String) -> Boolean) = synchronized(lock) {
        val cards = all()
        val left = cards.map { c -> c.copy(lines = c.lines.filter { it.chat.isEmpty() || keep(it.chat) }, chats = c.chats.filterKeys(keep)) }
            .filter { it.lines.isNotEmpty() }
        if (left != cards) write(left)
    }

    /** A chat was deleted for good. */
    fun forget(chat: String) = only { it != chat }
    fun sweep(live: Set<String>) = only { it in live }

    /** A restore adds the cards and the lines this phone lacks, and changes nothing that is here. */
    fun mergeFrom(other: List<Card>): Int = synchronized(lock) {
        val mine = all()
        val byId = mine.associateBy { it.id }
        var added = 0
        val merged = mine.map { c ->
            val seen = c.lines.mapTo(HashSet()) { it.id }
            val more = other.filter { it.id == c.id }.flatMap { it.lines }.filter { seen.add(it.id) }
            added += more.size
            if (more.isEmpty()) c else c.copy(lines = c.lines + more)
        } + other.filter { it.id !in byId }.onEach { added += it.lines.size }
        if (added > 0) write(merged)
        added
    }

    companion object {
        const val FILE_NAME = "topics.json"
        fun of(context: Context): ThreadLedger {
            DeviceKey.init(context)
            return ThreadLedger(File(context.filesDir, FILE_NAME))
        }

        private val GAPS = Regex("\\s+")
        /** A secret is never written in a card. */
        private fun clean(text: String) = BackupSecretValues.text(GAPS.replace(text, " ").trim())

        fun encode(cards: List<Card>): JSONArray = JSONArray().apply { cards.forEach { c ->
            put(JSONObject().put("id", c.id).put("title", c.title).put("project", c.project).put("updated", c.updated)
                .put("chats", JSONObject().apply { c.chats.forEach { (k, v) -> put(k, v) } })
                .put("lines", JSONArray().apply { c.lines.forEach { l ->
                    put(JSONObject().put("id", l.id).put("kind", l.kind.name).put("text", l.text).put("chat", l.chat)
                        .put("message", l.message).put("at", l.at).put("his", l.his).put("done", l.done).put("was", JSONArray(l.was)))
                } }))
        } }

        /** Throws on anything malformed (a damaged file or backup is never half read). */
        fun decode(rows: JSONArray): List<Card> = (0 until rows.length()).map { i ->
            val c = rows.getJSONObject(i)
            val lines = c.getJSONArray("lines")
            val chats = c.optJSONObject("chats") ?: JSONObject()
            Card(c.getString("id").also { require(it.isNotBlank()) { "topic without an identifier" } }, clean(c.getString("title")),
                c.optString("project"), c.optLong("updated"), (0 until lines.length()).map { n ->
                    val l = lines.getJSONObject(n)
                    val was = l.optJSONArray("was") ?: JSONArray()
                    Line(l.getString("id"), Kind.valueOf(l.getString("kind")), clean(l.getString("text")), l.optString("chat"),
                        l.optLong("message"), l.optLong("at"), l.optBoolean("his"), l.optBoolean("done"),
                        (0 until was.length()).map { clean(was.getString(it)) })
                }, chats.keys().asSequence().associateWith { chats.getLong(it) })
        }.also { all -> require(all.distinctBy { it.id }.size == all.size) { "the same topic twice" } }
    }
}
