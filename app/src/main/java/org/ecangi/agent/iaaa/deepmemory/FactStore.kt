package org.ecangi.agent.iaaa.deepmemory

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Long-term facts about the owner (Letta's "core memory" + mem0's fact list, both Apache-2.0, simplified).
 * Nothing is ever lost: a changed fact keeps every earlier wording with its date, and the owner's delete
 * only moves a fact to the trash, from where it can be restored. PROFILE facts are read with every message.
 */
class FactStore(private val file: File, private val backend: FactBackend? = null) {
    enum class Kind { PROFILE, FACT }
    /**
     * Lifecycle of a fact. CONFIRMED = the owner said it (or corrected it); PROVISIONAL = inferred (optional model
     * extraction); CONTRADICTED = conflicts with a confirmed fact and waits for the owner; SUPERSEDED = replaced.
     * An inferred statement never overwrites a confirmed fact: it is kept beside it as CONTRADICTED.
     */
    enum class Status { CONFIRMED, PROVISIONAL, CONTRADICTED, SUPERSEDED }
    data class Version(val text: String, val at: Long)
    data class Fact(val id: String, val text: String, val kind: Kind, val created: Long, val updated: Long,
                    val history: List<Version> = emptyList(), val trashed: Boolean = false, val source: String = "chat",
                    val status: Status = Status.CONFIRMED, val sensitive: Boolean = false, val project: String = "",
                    val contradicts: String = "",
                    /** One current value per slot (name, residence, work, job, family:…); a new value is a correction. */
                    val slot: String = "",
                    /** C4-AUD-03: the record this one was derived from ("note:<id>"); empty when it stands on its own. */
                    val origin: String = "")

    /** Set when the file could not be opened (its copy is kept as .damaged-…); shown on the memory screen. */
    @Volatile var damaged: String? = null
        private set

    private var facts: List<Fact>? = null

    @Synchronized fun all(includeTrashed: Boolean = false): List<Fact> = load().filter { includeTrashed || !it.trashed }
    @Synchronized fun profile(): List<Fact> = all().filter { it.kind == Kind.PROFILE }

    /** Adds a fact unless it is a secret or already known (same words); returns the stored fact. */
    @Synchronized fun add(text: String, kind: Kind, source: String = "chat", now: Long = System.currentTimeMillis(),
                          status: Status = Status.PROVISIONAL, project: String = "", origin: String = ""): Fact? {
        val clean = text.trim()
        if (clean.isEmpty() || SecretFilter.isSecret(clean)) return null
        val committed = load()
        // Already known on its own: it stays independent (deleting the new source later does not remove it).
        // C4 third audit: the same words from stronger evidence raise authority, never a repetition of inference:
        // the owner confirming a provisional inference confirms it (with his provenance); his own independent words
        // make a note-derived fact independent of that note. Nothing else changes.
        committed.firstOrNull { !it.trashed && same(it.text, clean) }?.let { old ->
            val stronger = status == Status.CONFIRMED && old.status == Status.PROVISIONAL
            val independent = status == Status.CONFIRMED && origin.isEmpty() && old.origin.isNotEmpty()
            if (!stronger && !independent) return old
            val next = old.copy(updated = now, status = if (stronger) Status.CONFIRMED else old.status,
                source = if (stronger) source else old.source, origin = if (stronger || independent) origin else old.origin)
            return if (save(committed.map { if (it.id == old.id) next else it })) next else null
        }
        val fact = Fact(UUID.randomUUID().toString(), clean, kind, now, now, source = source, status = status,
            sensitive = Sensitivity.isSensitive(clean), project = project, origin = origin)
        return if (save(committed + fact)) fact else null
    }

    /** New wording for a fact; the old wording stays in its history ("was …, now …"). */
    /**
     * New wording for a fact; the old wording stays in its history ("was …, now …"). [byOwner] = his own words or
     * correction. An inferred change to a CONFIRMED fact does not overwrite it: it is stored as CONTRADICTED beside it.
     */
    @Synchronized fun update(id: String, text: String, source: String = "chat", now: Long = System.currentTimeMillis(),
                             byOwner: Boolean = true): Fact? {
        val clean = text.trim()
        if (clean.isEmpty() || SecretFilter.isSecret(clean)) return null
        val list = load().toMutableList()
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return null
        val old = list[i]
        if (same(old.text, clean)) return old
        if (!byOwner && old.status == Status.CONFIRMED) {
            // The same doubt is kept once, however often it is said again.
            list.firstOrNull { it.contradicts == old.id && it.status == Status.CONTRADICTED && same(it.text, clean) }?.let { return it }
            val doubt = Fact(UUID.randomUUID().toString(), clean, old.kind, now, now, source = source, status = Status.CONTRADICTED,
                sensitive = Sensitivity.isSensitive(clean), project = old.project, contradicts = old.id, slot = old.slot)
            list += doubt; return if (save(list)) doubt else null
        }
        // His correction is his own statement: it no longer depends on the note it was derived from.
        list[i] = old.copy(text = clean, updated = now, history = old.history + Version(old.text, old.updated), source = source,
            status = if (byOwner) Status.CONFIRMED else old.status, sensitive = old.sensitive || Sensitivity.isSensitive(clean),
            origin = if (byOwner) "" else old.origin)
        // His correction settles any doubt that was waiting on this fact.
        if (byOwner) list.indices.filter { list[it].contradicts == id && list[it].status == Status.CONTRADICTED }
            .forEach { list[it] = list[it].copy(status = Status.SUPERSEDED, updated = now) }
        return if (save(list)) list[i] else null
    }

    /** The owner's own words for a slot: the current value is corrected (history kept), or the slot is created. */
    @Synchronized fun upsertSlot(slot: String, text: String, kind: Kind, now: Long = System.currentTimeMillis()): Fact? {
        val committed = load()
        val existing = committed.firstOrNull { !it.trashed && it.slot == slot && it.status == Status.CONFIRMED }
        // Read by rules, not confirmed by him: a different value waits beside the confirmed one until he confirms it.
        if (existing != null) return update(existing.id, text, source = "owner-words", now = now, byOwner = false)
        val clean = text.trim()
        if (clean.isEmpty() || SecretFilter.isSecret(clean)) return null
        val i = committed.indexOfFirst { !it.trashed && same(it.text, clean) }
        val old = committed.getOrNull(i)
        // His own words for the slot confirm an inference or a note-derived copy of the same words (independent of the note).
        if (old != null && old.slot == slot && old.status == Status.CONFIRMED && old.origin.isEmpty()) return old
        val fact = old?.copy(slot = slot, status = Status.CONFIRMED, source = "owner", origin = "", updated = now) ?: Fact(UUID.randomUUID().toString(), clean, kind, now, now,
            source = "owner", status = Status.CONFIRMED, sensitive = Sensitivity.isSensitive(clean), slot = slot)
        val staged = if (i < 0) committed + fact else committed.toMutableList().apply { this[i] = fact }
        return if (save(staged)) fact else null
    }

    /** The owner confirms a fact on the memory screen: a doubt replaces the fact it contradicted (history kept). */
    @Synchronized fun confirm(id: String, now: Long = System.currentTimeMillis()): Boolean {
        val f = load().firstOrNull { it.id == id } ?: return false
        if (f.status == Status.CONTRADICTED && f.contradicts.isNotEmpty() && load().any { it.id == f.contradicts }) {
            // The correction settles this doubt only if the write succeeds.
            return update(f.contradicts, f.text, source = "owner", now = now, byOwner = true) != null
        }
        return change(id) { it.copy(status = Status.CONFIRMED, updated = now) }
    }

    @Synchronized fun setKind(id: String, kind: Kind, now: Long = System.currentTimeMillis()): Boolean = change(id) { it.copy(kind = kind, updated = now) }
    @Synchronized fun trash(id: String, now: Long = System.currentTimeMillis()): Boolean = change(id) { it.copy(trashed = true, updated = now) }
    @Synchronized fun restore(id: String, now: Long = System.currentTimeMillis()): Boolean = change(id) { it.copy(trashed = false, updated = now) }

    @Synchronized fun toJson(): JSONArray = JSONArray().apply { load().forEach { put(encode(it)) } }

    /** Restores from a backup without losing anything on either side; returns how many facts changed. */
    @Synchronized fun mergeFrom(array: JSONArray): Int {
        val list = load().toMutableList()
        var changed = 0
        for (i in 0 until array.length()) {
            // C4-AUD-08: a version of the wording that holds a secret (an older backup) is not restored either.
            val incoming = runCatching { decode(array.getJSONObject(i)) }.getOrNull()
                ?.let { f -> f.copy(history = f.history.filterNot { SecretFilter.isSecret(it.text) }) } ?: continue
            if (SecretFilter.isSecret(incoming.text)) continue
            val at = list.indexOfFirst { it.id == incoming.id }
            if (at < 0) {
                if (list.none { same(it.text, incoming.text) }) { list += incoming; changed++ }
                continue
            }
            val mine = list[at]
            val newer = if (incoming.updated > mine.updated) incoming else mine
            val older = if (newer === incoming) mine else incoming
            val history = (mine.history + incoming.history + listOfNotNull(
                Version(older.text, older.updated).takeIf { !same(older.text, newer.text) })).distinct().sortedBy { it.at }
            val merged = newer.copy(history = history)
            if (merged != mine) { list[at] = merged; changed++ }
        }
        if (changed > 0 && !save(list)) throw SecureJson.Damaged("memory is not writable now; nothing was restored")
        return changed
    }

    private fun change(id: String, edit: (Fact) -> Fact): Boolean {
        val list = load().toMutableList()
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return false
        list[i] = edit(list[i])
        return save(list)
    }

    private fun same(a: String, b: String) = TextIndex.normalize(a).trim() == TextIndex.normalize(b).trim()

    private fun load(): List<Fact> = facts ?: run {
        var read = emptyList<Fact>()
        try {
            if (backend != null) read = backend.readAll() else
            SecureJson.read(file) { text ->
                val t = text.trim()
                // v2 file: {"version":2,"facts":[…]}; v1: a plain array (migrated on the next write).
                val legacyLocalFile = !t.startsWith("{")
                val array = if (legacyLocalFile) JSONArray(t) else JSONObject(t).getJSONArray("facts")
                read = (0 until array.length()).mapNotNull {
                    runCatching { decode(array.getJSONObject(it), legacyLocalFile) }.getOrNull()
                }
            }
        } catch (e: SecureJson.Damaged) {
            // Nothing is overwritten (SecureJson refuses), nothing is cached: the next read tries again.
            if (damaged == null && backend == null) runCatching { file.copyTo(File(file.path + ".damaged-" + System.currentTimeMillis()), overwrite = true) }
            damaged = file.name
            return emptyList()
        }
        damaged = null
        read.also { facts = it }
    }

    /** Only publish staged facts after the encrypted file is committed. A failed write leaves the last
     * committed in-session view intact, even when the file cannot be re-read until the key returns. */
    private fun save(staged: List<Fact>): Boolean {
        val before = facts ?: return false  // initial read failed; do not overwrite unreadable data
        return if (backend != null) commitRows(backend, before, staged) else saveFile(staged)
    }

    private fun saveFile(staged: List<Fact>): Boolean {
        val payload = JSONArray().apply { staged.forEach { put(encode(it)) } }
        val ok = attempt { SecureJson.write(file, JSONObject().put("version", SCHEMA).put("facts", payload).toString()) }
        if (ok) facts = staged
        return ok
    }

    private fun attempt(write: () -> Unit): Boolean = try {
        write()
        true
    } catch (_: SecureJson.Damaged) {
        false
    } catch (_: IOException) {
        false
    } catch (_: SecurityException) {
        false
    }

    /** Row storage: only the facts that changed (or are new, or are gone) are written, in one atomic step. */
    private fun commitRows(rows: FactBackend, before: List<Fact>, staged: List<Fact>): Boolean {
        val old = HashMap<String, Fact>(before.size * 2)
        before.forEach { old[it.id] = it }
        val upserts = staged.filter { old[it.id] != it }
        val kept = staged.mapTo(HashSet()) { it.id }
        val removed = before.map { it.id }.filter { it !in kept }
        val ok = (upserts.isEmpty() && removed.isEmpty()) || attempt { rows.write(upserts, removed) }
        if (ok) facts = staged
        return ok
    }

    /** Checks that the store has a readable snapshot; each write checks the key and file independently. */
    /**
     * C3: the owner says which of disagreeing confirmed records is right. The others are not deleted: they become
     * SUPERSEDED, keep their text and history, and point to the record he chose (contradicts = its id), so the
     * decision stays traceable. Only he can do this; nothing settles a conflict automatically.
     */
    @Synchronized fun settle(keepId: String, disputed: Collection<String>, now: Long = System.currentTimeMillis()): Fact? {
        val list = load().toMutableList()
        val k = list.indexOfFirst { it.id == keepId && !it.trashed }
        if (k < 0) return null
        list.indices.filter { list[it].id in disputed && list[it].id != keepId && !list[it].trashed }.forEach { i ->
            list[i] = list[i].copy(status = Status.SUPERSEDED, contradicts = keepId, updated = now)
        }
        list[k] = list[k].copy(status = Status.CONFIRMED, source = "owner", updated = now)
        return if (save(list)) list[k] else null
    }

    /** C4-AUD-03: records the note a fact was migrated from (only for a migrated fact that has no origin yet). */
    /**
     * C4-AUD-09: returns how many facts were linked; 0 = nothing needed linking (durable, complete); null = the store could
     * not be read or written, so nothing is known to be linked and the caller must not treat the migration as complete.
     */
    @Synchronized fun linkOrigins(origins: Map<String, String>): Int? {
        val list = load()
        if (facts == null) return null
        var n = 0
        val next = list.map { f -> origins[f.id]?.takeIf { f.origin.isEmpty() && f.source == "notes" }?.let { n++; f.copy(origin = it) } ?: f }
        if (n == 0) return 0
        return if (save(next)) n else null
    }

    /** C2 verification: the restore placed [text] here, under its own id or as the same fact already known. */
    /** The owner deleted these words (a trashed fact): a model inference must not bring them back. */
    @Synchronized fun deletedByOwner(text: String): Boolean = load().any { it.trashed && same(it.text, text) }

    @Synchronized internal fun holds(id: String, text: String): Boolean = load().any { it.id == id || same(it.text, text) }

    @Synchronized fun healthy(): Boolean { load(); return damaged == null && facts != null }

    companion object {
        const val SCHEMA = 2
        fun encode(f: Fact): JSONObject = JSONObject().put("id", f.id).put("text", f.text).put("kind", f.kind.name)
            .put("created", f.created).put("updated", f.updated).put("trashed", f.trashed).put("source", f.source)
            .put("status", f.status.name).put("sensitive", f.sensitive).put("project", f.project).put("contradicts", f.contradicts).put("slot", f.slot)
            .put("origin", f.origin)
            .put("history", JSONArray().apply { f.history.forEach { put(JSONObject().put("text", it.text).put("at", it.at)) } })

        fun decode(o: JSONObject): Fact = decode(o, legacyLocalFile = false)

        private fun decode(o: JSONObject, legacyLocalFile: Boolean): Fact {
            // Only the original local array format predates the status field.
            // A written but unknown state, or a statusless import, is never evidence of confirmation.
            val status = if (legacyLocalFile && !o.has("status")) Status.CONFIRMED else {
                val stored = o.opt("status") as? String
                Status.values().firstOrNull { it.name == stored } ?: Status.PROVISIONAL
            }
            val h = o.optJSONArray("history") ?: JSONArray()
            return Fact(o.getString("id"), o.getString("text"),
                runCatching { Kind.valueOf(o.optString("kind")) }.getOrDefault(Kind.FACT),
                o.optLong("created"), o.optLong("updated"),
                (0 until h.length()).map { Version(h.getJSONObject(it).getString("text"), h.getJSONObject(it).optLong("at")) },
                o.optBoolean("trashed"), o.optString("source", "chat"),
                status,
                o.optBoolean("sensitive"), o.optString("project"), o.optString("contradicts"), o.optString("slot"), o.optString("origin"))
        }
    }
}
