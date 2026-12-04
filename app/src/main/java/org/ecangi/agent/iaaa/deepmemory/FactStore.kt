package org.ecangi.agent.iaaa.deepmemory

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.GeneralSecurityException
import java.util.UUID

/**
 * Long-term facts about the owner (Letta's "core memory" + mem0's fact list, both Apache-2.0, simplified).
 * Nothing is ever lost: a changed fact keeps every earlier wording with its date, and the owner's delete
 * only moves a fact to the trash, from where it can be restored. PROFILE facts are read with every message.
 */
class FactStore(private val file: File) {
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
                    val slot: String = "")

    /** Read or write trouble; original bytes stay at their paths for explicit recovery. */
    @Volatile var damaged: String? = null
        private set
    @Volatile var recoveredPrevious: Boolean = false
        private set

    /** The last snapshot successfully read or saved. Mutations work on a separate list. */
    private var facts: List<Fact>? = null

    @Synchronized fun all(includeTrashed: Boolean = false): List<Fact> = load().filter { includeTrashed || !it.trashed }
    @Synchronized fun profile(): List<Fact> = all().filter { it.kind == Kind.PROFILE }

    /** Adds a fact unless it is a secret or already known (same words); returns the stored fact. */
    @Synchronized fun add(text: String, kind: Kind, source: String = "chat", now: Long = System.currentTimeMillis(),
                          status: Status = Status.PROVISIONAL, project: String = ""): Fact? {
        val clean = text.trim()
        if (clean.isEmpty() || SecretFilter.isSecret(clean)) return null
        val committed = forMutation() ?: return null
        committed.firstOrNull { !it.trashed && same(it.text, clean) }?.let { return it }
        val fact = Fact(UUID.randomUUID().toString(), clean, kind, now, now, source = source, status = status,
            sensitive = Sensitivity.isSensitive(clean), project = project)
        return if (save(committed + fact)) fact else null
    }

    /**
     * New wording for a fact; the old wording stays in its history ("was …, now …"). [byOwner] = his own words or
     * correction. An inferred change to a CONFIRMED fact does not overwrite it: it is stored as CONTRADICTED beside it.
     */
    @Synchronized fun update(id: String, text: String, source: String = "chat", now: Long = System.currentTimeMillis(),
                             byOwner: Boolean = true): Fact? {
        val clean = text.trim()
        if (clean.isEmpty() || SecretFilter.isSecret(clean)) return null
        val list = forMutation()?.toMutableList() ?: return null
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return null
        val old = list[i]
        if (same(old.text, clean)) return old
        if (!byOwner && old.status == Status.CONFIRMED) {
            // The same doubt is kept once, however often it is said again.
            list.firstOrNull { it.contradicts == old.id && it.status == Status.CONTRADICTED && same(it.text, clean) }?.let { return it }
            val doubt = Fact(UUID.randomUUID().toString(), clean, old.kind, now, now, source = source, status = Status.CONTRADICTED,
                sensitive = Sensitivity.isSensitive(clean), project = old.project, contradicts = old.id, slot = old.slot)
            list += doubt
            return if (save(list)) doubt else null
        }
        list[i] = old.copy(text = clean, updated = now, history = old.history + Version(old.text, old.updated), source = source,
            status = if (byOwner) Status.CONFIRMED else old.status, sensitive = old.sensitive || Sensitivity.isSensitive(clean))
        // His correction settles any doubt that was waiting on this fact.
        if (byOwner) list.indices.filter { list[it].contradicts == id && list[it].status == Status.CONTRADICTED }
            .forEach { list[it] = list[it].copy(status = Status.SUPERSEDED, updated = now) }
        return if (save(list)) list[i] else null
    }

    /** The owner's own words for a slot: the current value is corrected (history kept), or the slot is created. */
    @Synchronized fun upsertSlot(slot: String, text: String, kind: Kind, now: Long = System.currentTimeMillis()): Fact? {
        val clean = text.trim()
        if (clean.isEmpty() || SecretFilter.isSecret(clean)) return null
        val committed = forMutation() ?: return null
        val existing = committed.firstOrNull { !it.trashed && it.slot == slot && it.status == Status.CONFIRMED }
        // Read by rules, not confirmed by him: a different value waits beside the confirmed one until he confirms it.
        if (existing != null) return update(existing.id, clean, source = "owner-words", now = now, byOwner = false)
        val index = committed.indexOfFirst { !it.trashed && same(it.text, clean) }
        val candidate = committed.toMutableList()
        val fact = if (index < 0) Fact(UUID.randomUUID().toString(), clean, kind, now, now, source = "owner",
            status = Status.CONFIRMED, sensitive = Sensitivity.isSensitive(clean), slot = slot)
            else committed[index].copy(slot = slot)
        if (index < 0) candidate += fact else {
            if (committed[index] == fact) return fact
            candidate[index] = fact
        }
        return if (save(candidate)) fact else null
    }

    /** The owner confirms a fact on the memory screen: a doubt replaces the fact it contradicted (history kept). */
    @Synchronized fun confirm(id: String, now: Long = System.currentTimeMillis()): Boolean {
        val committed = forMutation() ?: return false
        val f = committed.firstOrNull { it.id == id } ?: return false
        if (f.status == Status.CONTRADICTED && f.contradicts.isNotEmpty() && committed.any { it.id == f.contradicts }) {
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
        val list = forMutation()?.toMutableList() ?: throw SecureJson.Damaged("facts unavailable for restore")
        var changed = 0
        for (i in 0 until array.length()) {
            val incoming = runCatching { decode(array.getJSONObject(i)) }.getOrNull() ?: continue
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
        val list = forMutation()?.toMutableList() ?: return false
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return false
        list[i] = edit(list[i])
        return save(list)
    }

    private fun same(a: String, b: String) = TextIndex.normalize(a).trim() == TextIndex.normalize(b).trim()

    private val previous get() = File(file.path + ".prev")
    private fun absent(file: File) = Files.notExists(file.toPath(), LinkOption.NOFOLLOW_LINKS)
    private fun forMutation(): List<Fact>? = try { load(); facts } catch (_: SecureJson.Damaged) { null }

    @Synchronized internal fun <T> lockedForRestore(run: () -> T): T = run()
    @Synchronized internal fun invalidateAfterRestore() { facts = null; damaged = null }
    private fun checkRestore() {
        if (file.name == "facts.json" && file.parentFile?.name == "deepmemory")
            MemoryRestoreJournal.requireNoPending(file.parentFile!!.parentFile!!)
    }

    private fun load(): List<Fact> {
        checkRestore()
        facts?.let { return it }
        val missing = absent(file)
        recoveredPrevious = false
        val failed = try {
            if (!missing) return readFacts(file).also { facts = it; damaged = null }
            if (absent(previous)) return emptyList<Fact>().also { facts = it; damaged = null }
            null
        } catch (e: Exception) { e }
        damaged = file.name
        if (failed !is MissingFactsKey && !DeviceKey.lost && (!DeviceKey.onPhone || DeviceKey.get() != null) && !absent(previous)) {
            try {
                return readFacts(previous).also { recoveredPrevious = true }
            } catch (e: Exception) {
                throw SecureJson.Damaged("facts and previous copy are unreadable", failed ?: e)
            }
        }
        throw SecureJson.Damaged("facts are unreadable", failed)
    }

    private class MissingFactsKey : IOException("facts key is unavailable")

    private fun readFacts(source: File): List<Fact> {
        val stored = source.readBytes()
        val data = if (MemoryCrypto.isSealed(stored)) MemoryCrypto.open(DeviceKey.get() ?: throw MissingFactsKey(), stored) else stored
        val root = Json.parseToJsonElement(Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString())
        val legacy = root is JsonArray
        val rows = if (root is JsonArray) root else {
            require(root is JsonObject && root["version"] == JsonPrimitive(SCHEMA)) { "unsupported facts schema" }
            root["facts"] as? JsonArray ?: error("missing facts list")
        }
        return rows.map { decodeStored(it as? JsonObject ?: error("invalid fact row"), legacy) }
            .also { list -> require(list.map { it.id }.toSet().size == list.size) { "duplicate fact ID" } }
    }

    private fun decodeStored(row: JsonObject, legacy: Boolean): Fact {
        fun scalar(key: String): JsonPrimitive? = row[key]?.let { it as? JsonPrimitive ?: error("invalid $key") }
        fun string(key: String, default: String? = null): String =
            scalar(key)?.let { require(it.isString) { "invalid $key" }; it.content } ?: default ?: error("missing $key")
        fun timestamp(obj: JsonObject, key: String, default: Long? = null): Long = obj[key]?.let {
            (it as? JsonPrimitive)?.takeUnless { x -> x.isString }?.content?.toLongOrNull() ?: error("invalid $key")
        } ?: default ?: error("missing $key")
        fun flag(key: String, default: Boolean? = false): Boolean = when (scalar(key)) {
            JsonPrimitive(true) -> true
            JsonPrimitive(false) -> false
            null -> default ?: error("missing $key")
            else -> error("invalid $key")
        }
        val id = string("id")
        val text = string("text")
        require(id.isNotBlank() && text.isNotBlank()) { "empty fact" }
        val versions = row["history"]?.let { value ->
            (value as? JsonArray ?: error("invalid history")).map { e ->
                val item = e as? JsonObject ?: error("invalid fact version")
                val wording = (item["text"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: error("invalid version wording")
                Version(wording, timestamp(item, "at"))
            }
        }.orEmpty()
        val kind = Kind.valueOf(string("kind", "FACT".takeIf { legacy }))
        val status = Status.valueOf(string("status", "CONFIRMED".takeIf { legacy }))
        val defaultTime = 0L.takeIf { legacy }
        return Fact(id, text, kind, timestamp(row, "created", defaultTime), timestamp(row, "updated", defaultTime), versions,
            flag("trashed", false.takeIf { legacy }), string("source", "chat"), status, flag("sensitive"),
            string("project", ""), string("contradicts", ""), string("slot", ""))
    }

    /** Publish the staged snapshot only after the durable write; keep the committed one if storage fails. */
    private fun save(candidate: List<Fact>): Boolean {
        if (facts == null) return false
        val snapshot = candidate.toList()
        val encoded = JSONArray().apply { snapshot.forEach { put(encode(it)) } }
        return try {
            val onDisk = if (!absent(file)) readFacts(file) else if (absent(previous)) emptyList() else
                throw SecureJson.Damaged("current facts missing; explicit recovery is required")
            if (onDisk != facts) throw SecureJson.Damaged("facts changed on disk; nothing was overwritten")
            SecureJson.write(file, JSONObject().put("version", SCHEMA).put("facts", encoded).toString())
            facts = snapshot
            damaged = null
            true
        } catch (e: Exception) {
            if (e !is SecureJson.Damaged && e !is IOException && e !is SecurityException && e !is GeneralSecurityException &&
                e !is IllegalArgumentException && e !is IllegalStateException) throw e
            damaged = file.name
            false
        }
    }

    /** Used before backing up; a failed save stays visible until the next successful save. */
    @Synchronized fun healthy(): Boolean = forMutation() != null && damaged == null

    companion object {
        const val SCHEMA = 2
        fun encode(f: Fact): JSONObject = JSONObject().put("id", f.id).put("text", f.text).put("kind", f.kind.name)
            .put("created", f.created).put("updated", f.updated).put("trashed", f.trashed).put("source", f.source)
            .put("status", f.status.name).put("sensitive", f.sensitive).put("project", f.project).put("contradicts", f.contradicts).put("slot", f.slot)
            .put("history", JSONArray().apply { f.history.forEach { put(JSONObject().put("text", it.text).put("at", it.at)) } })

        fun decode(o: JSONObject): Fact {
            val h = o.optJSONArray("history") ?: JSONArray()
            return Fact(o.getString("id"), o.getString("text"),
                runCatching { Kind.valueOf(o.optString("kind")) }.getOrDefault(Kind.FACT),
                o.optLong("created"), o.optLong("updated"),
                (0 until h.length()).map { Version(h.getJSONObject(it).getString("text"), h.getJSONObject(it).optLong("at")) },
                o.optBoolean("trashed"), o.optString("source", "chat"),
                runCatching { Status.valueOf(o.optString("status")) }.getOrDefault(Status.CONFIRMED),
                o.optBoolean("sensitive"), o.optString("project"), o.optString("contradicts"), o.optString("slot"))
        }
    }
}
