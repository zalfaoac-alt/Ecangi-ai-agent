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
class FactStore(file: File, private val backend: FactBackend = FileFactBackend(file)) {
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

    /** Set when the facts could not be opened (a file keeps its copy as .damaged-…); shown on the memory screen. */
    val damaged: String? get() = backend.damaged

    /** Reads never throw: an unreadable store looks empty here and says so through [damaged] and [healthy]. */
    private fun <T> read(empty: T, from: () -> T): T = try { from() } catch (_: SecureJson.Damaged) { empty }

    @Synchronized fun all(includeTrashed: Boolean = false): List<Fact> = read(emptyList()) {
        ArrayList<Fact>().also { out -> backend.scan { if (includeTrashed || !it.trashed) out += it } }
    }
    @Synchronized fun profile(): List<Fact> = read(emptyList()) { backend.matching(FactIndex.PROFILE, "") }
    @Synchronized fun get(id: String): Fact? = read(null) { backend.byId(id) }
    @Synchronized fun count(): Long = read(0L) { backend.count() }

    /**
     * The facts one question needs when the store is large: the profile, the best matches, and everything that decides
     * which of them is current (same subject, doubts and their targets). Below [WHOLE_STORE] it is simply every fact.
     */
    @Synchronized fun working(question: String): List<Fact> = read(emptyList()) {
        if (backend.count() <= WHOLE_STORE) return@read all(includeTrashed = true)
        val chosen = LinkedHashMap<String, Fact>()
        (backend.matching(FactIndex.PROFILE, "") + backend.matching(FactIndex.SLOTTED, "") +
            (ArchiveQuery.match(question)?.let { backend.search(it, RELATED) } ?: emptyList())).forEach { chosen[it.id] = it }
        chosen.values.toList().forEach { f ->
            (backend.matching(FactIndex.SLOT, f.slot) + backend.matching(FactIndex.DOUBTS, f.id) +
                listOfNotNull(backend.byId(f.contradicts)))
                .forEach { chosen[it.id] = it }
        }
        chosen.values.toList()
    }

    /** Adds a fact unless it is a secret or already known (same words); returns the stored fact. */
    @Synchronized fun add(text: String, kind: Kind, source: String = "chat", now: Long = System.currentTimeMillis(),
                          status: Status = Status.PROVISIONAL, project: String = "", origin: String = ""): Fact? {
        val clean = text.trim()
        if (clean.isEmpty() || SecretFilter.isSecret(clean)) return null
        return try {
            // Already known on its own: it stays independent (deleting the new source later does not remove it).
            // C4 third audit: the same words from stronger evidence raise authority, never a repetition of inference:
            // the owner confirming a provisional inference confirms it (with his provenance); his own independent words
            // make a note-derived fact independent of that note. Nothing else changes.
            val old = backend.withNorm(norm(clean)).firstOrNull { !it.trashed }
            if (old != null) strengthen(old, status, source, origin, now) else {
                val fact = Fact(UUID.randomUUID().toString(), clean, kind, now, now, source = source, status = status,
                    sensitive = Sensitivity.isSensitive(clean), project = project, origin = origin)
                fact.takeIf { put(listOf(it)) }
            }
        } catch (_: SecureJson.Damaged) { null }
    }

    private fun strengthen(old: Fact, status: Status, source: String, origin: String, now: Long): Fact? {
        val stronger = status == Status.CONFIRMED && old.status == Status.PROVISIONAL
        val independent = status == Status.CONFIRMED && origin.isEmpty() && old.origin.isNotEmpty()
        if (!stronger && !independent) return old
        val next = old.copy(updated = now, status = if (stronger) Status.CONFIRMED else old.status,
            source = if (stronger) source else old.source, origin = if (stronger || independent) origin else old.origin)
        return next.takeIf { put(listOf(it)) }
    }

    /**
     * New wording for a fact; the old wording stays in its history ("was …, now …"). [byOwner] = his own words or
     * correction. An inferred change to a CONFIRMED fact does not overwrite it: it is stored as CONTRADICTED beside it.
     */
    @Synchronized fun update(id: String, text: String, source: String = "chat", now: Long = System.currentTimeMillis(),
                             byOwner: Boolean = true): Fact? {
        val clean = text.trim()
        if (clean.isEmpty() || SecretFilter.isSecret(clean)) return null
        return try {
            val old = backend.byId(id)
            when {
                old == null -> null
                same(old.text, clean) -> old
                !byOwner && old.status == Status.CONFIRMED -> doubt(old, clean, source, now)
                else -> correct(old, clean, source, now, byOwner)
            }
        } catch (_: SecureJson.Damaged) { null }
    }

    private fun doubt(old: Fact, clean: String, source: String, now: Long): Fact? {
        // The same doubt is kept once, however often it is said again.
        backend.matching(FactIndex.DOUBTS, old.id).firstOrNull { it.status == Status.CONTRADICTED && same(it.text, clean) }?.let { return it }
        val doubt = Fact(UUID.randomUUID().toString(), clean, old.kind, now, now, source = source, status = Status.CONTRADICTED,
            sensitive = Sensitivity.isSensitive(clean), project = old.project, contradicts = old.id, slot = old.slot)
        return doubt.takeIf { put(listOf(it)) }
    }

    private fun correct(old: Fact, clean: String, source: String, now: Long, byOwner: Boolean): Fact? {
        // His correction is his own statement: it no longer depends on the note it was derived from.
        val next = old.copy(text = clean, updated = now, history = old.history + Version(old.text, old.updated), source = source,
            status = if (byOwner) Status.CONFIRMED else old.status, sensitive = old.sensitive || Sensitivity.isSensitive(clean),
            origin = if (byOwner) "" else old.origin)
        // His correction settles any doubt that was waiting on this fact.
        val settled = if (!byOwner) emptyList() else backend.matching(FactIndex.DOUBTS, old.id).filter { it.status == Status.CONTRADICTED }
            .map { it.copy(status = Status.SUPERSEDED, updated = now) }
        return next.takeIf { put(listOf(next) + settled) }
    }

    /** The owner's own words for a slot: the current value is corrected (history kept), or the slot is created. */
    @Synchronized fun upsertSlot(slot: String, text: String, kind: Kind, now: Long = System.currentTimeMillis()): Fact? {
        val clean = text.trim()
        return try {
            val existing = backend.matching(FactIndex.SLOT, slot).firstOrNull { !it.trashed && it.status == Status.CONFIRMED }
            when {
                // Read by rules, not confirmed by him: a different value waits beside the confirmed one until he confirms it.
                existing != null -> update(existing.id, text, source = "owner-words", now = now, byOwner = false)
                clean.isEmpty() || SecretFilter.isSecret(clean) -> null
                else -> slotted(slot, clean, kind, now)
            }
        } catch (_: SecureJson.Damaged) { null }
    }

    private fun slotted(slot: String, clean: String, kind: Kind, now: Long): Fact? {
        val old = backend.withNorm(norm(clean)).firstOrNull { !it.trashed }
        // His own words for the slot confirm an inference or a note-derived copy of the same words (independent of the note).
        if (old != null && old.slot == slot && old.status == Status.CONFIRMED && old.origin.isEmpty()) return old
        val fact = old?.copy(slot = slot, status = Status.CONFIRMED, source = "owner", origin = "", updated = now)
            ?: Fact(UUID.randomUUID().toString(), clean, kind, now, now, source = "owner", status = Status.CONFIRMED,
                sensitive = Sensitivity.isSensitive(clean), slot = slot)
        return fact.takeIf { put(listOf(it)) }
    }

    /** The owner confirms a fact on the memory screen: a doubt replaces the fact it contradicted (history kept). */
    @Synchronized fun confirm(id: String, now: Long = System.currentTimeMillis()): Boolean = try {
        val f = backend.byId(id)
        when {
            f == null -> false
            // The correction settles this doubt only if the write succeeds.
            f.status == Status.CONTRADICTED && f.contradicts.isNotEmpty() && backend.byId(f.contradicts) != null ->
                update(f.contradicts, f.text, source = "owner", now = now, byOwner = true) != null
            else -> put(listOf(f.copy(status = Status.CONFIRMED, updated = now)))
        }
    } catch (_: SecureJson.Damaged) { false }

    @Synchronized fun setKind(id: String, kind: Kind, now: Long = System.currentTimeMillis()): Boolean =
        change(id) { it.copy(kind = kind, updated = now) }
    @Synchronized fun trash(id: String, now: Long = System.currentTimeMillis()): Boolean =
        change(id) { it.copy(trashed = true, updated = now) }
    @Synchronized fun restore(id: String, now: Long = System.currentTimeMillis()): Boolean =
        change(id) { it.copy(trashed = false, updated = now) }

    @Synchronized fun toJson(): JSONArray = JSONArray().apply { read(Unit) { backend.scan { put(encode(it)) } } }

    /** Restores from a backup without losing anything on either side; returns how many facts changed. */
    @Synchronized fun mergeFrom(array: JSONArray): Int {
        val pending = Pending()
        var changed = 0
        try {
            for (i in 0 until array.length()) {
                // C4-AUD-08: a version of the wording that holds a secret (an older backup) is not restored either.
                val incoming = runCatching { decode(array.getJSONObject(i)) }.getOrNull()
                    ?.let { f -> f.copy(history = f.history.filterNot { SecretFilter.isSecret(it.text) }) } ?: continue
                if (SecretFilter.isSecret(incoming.text)) continue
                changed += merged(incoming, pending)
                if (pending.facts.size >= MERGE_BATCH) flush(pending)
            }
            flush(pending)
        } catch (_: SecureJson.Damaged) {
            throw SecureJson.Damaged("memory is not writable now; restore stopped, run it again")
        }
        return changed
    }

    /** Facts staged by a restore, written in batches; [norms] lets a repeated wording inside one backup be seen. */
    private class Pending {
        val facts = LinkedHashMap<String, Fact>()
        val norms = HashSet<String>()
        fun add(f: Fact) { facts[f.id] = f; norms += norm(f.text) }
    }

    private fun flush(pending: Pending) {
        if (pending.facts.isEmpty()) return
        if (!put(pending.facts.values.toList())) throw SecureJson.Damaged("not written")
        pending.facts.clear()
    }

    private fun merged(incoming: Fact, pending: Pending): Int {
        val mine = pending.facts[incoming.id] ?: backend.byId(incoming.id)
        if (mine == null) {
            val known = norm(incoming.text) in pending.norms || backend.withNorm(norm(incoming.text)).isNotEmpty()
            if (!known) pending.add(incoming)
            return if (known) 0 else 1
        }
        val newer = if (incoming.updated > mine.updated) incoming else mine
        val older = if (newer === incoming) mine else incoming
        val history = (mine.history + incoming.history + listOfNotNull(
            Version(older.text, older.updated).takeIf { !same(older.text, newer.text) })).distinct().sortedBy { it.at }
        val merged = newer.copy(history = history)
        if (merged == mine) return 0
        pending.add(merged)
        return 1
    }

    private fun change(id: String, edit: (Fact) -> Fact): Boolean = try {
        backend.byId(id)?.let { put(listOf(edit(it))) } ?: false
    } catch (_: SecureJson.Damaged) { false }

    private fun same(a: String, b: String) = norm(a) == norm(b)

    /** Writes the changed facts in one atomic step; false when the store cannot be written now. */
    private fun put(changed: List<Fact>): Boolean = try {
        backend.write(changed, emptyList())
        true
    } catch (_: SecureJson.Damaged) {
        false
    } catch (_: IOException) {
        false
    } catch (_: SecurityException) {
        false
    }

    /**
     * C3: the owner says which of disagreeing confirmed records is right. The others are not deleted: they become
     * SUPERSEDED, keep their text and history, and point to the record he chose (contradicts = its id), so the
     * decision stays traceable. Only he can do this; nothing settles a conflict automatically.
     */
    @Synchronized fun settle(keepId: String, disputed: Collection<String>, now: Long = System.currentTimeMillis()): Fact? = try {
        val keep = backend.byId(keepId)?.takeIf { !it.trashed }
        if (keep == null) null else {
            val others = disputed.filter { it != keepId }.mapNotNull { backend.byId(it) }.filter { !it.trashed }
                .map { it.copy(status = Status.SUPERSEDED, contradicts = keepId, updated = now) }
            val kept = keep.copy(status = Status.CONFIRMED, source = "owner", updated = now)
            kept.takeIf { put(others + kept) }
        }
    } catch (_: SecureJson.Damaged) { null }

    /**
     * C4-AUD-09: returns how many facts were linked; 0 = nothing needed linking (durable, complete); null = the store could
     * not be read or written, so nothing is known to be linked and the caller must not treat the migration as complete.
     */
    @Synchronized fun linkOrigins(origins: Map<String, String>): Int? = try {
        val linked = origins.mapNotNull { (id, origin) ->
            backend.byId(id)?.takeIf { it.origin.isEmpty() && it.source == "notes" }?.copy(origin = origin)
        }
        if (linked.isEmpty()) 0 else if (put(linked)) linked.size else null
    } catch (_: SecureJson.Damaged) { null }

    /** The owner deleted these words (a trashed fact): a model inference must not bring them back. */
    @Synchronized fun deletedByOwner(text: String): Boolean = read(false) { backend.withNorm(norm(text)).any { it.trashed } }

    /** C2 verification: the restore placed [text] here, under its own id or as the same fact already known. */
    @Synchronized internal fun holds(id: String, text: String): Boolean =
        read(false) { backend.byId(id) != null || backend.withNorm(norm(text)).isNotEmpty() }

    @Synchronized fun healthy(): Boolean = backend.healthy()

    companion object {
        const val SCHEMA = 2
        /** At or below this many facts every read sees the whole store; above it a question sees what it needs. */
        const val WHOLE_STORE = 5000L
        private const val RELATED = 200
        private const val MERGE_BATCH = 5000
        fun norm(text: String): String = TextIndex.normalize(text).trim()
        fun encode(f: Fact): JSONObject = JSONObject().put("id", f.id).put("text", f.text).put("kind", f.kind.name)
            .put("created", f.created).put("updated", f.updated).put("trashed", f.trashed).put("source", f.source)
            .put("status", f.status.name).put("sensitive", f.sensitive).put("project", f.project).put("contradicts", f.contradicts).put("slot", f.slot)
            .put("origin", f.origin)
            .put("history", JSONArray().apply { f.history.forEach { put(JSONObject().put("text", it.text).put("at", it.at)) } })

        fun decode(o: JSONObject): Fact = decode(o, legacyLocalFile = false)

        internal fun decode(o: JSONObject, legacyLocalFile: Boolean): Fact {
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
