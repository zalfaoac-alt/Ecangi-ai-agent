package org.ecangi.agent.iaaa.deepmemory

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Long-term facts about the owner (Letta's "core memory" + mem0's fact list, both Apache-2.0, simplified).
 * Nothing is ever lost: a changed fact keeps every earlier wording with its date, and the owner's delete
 * only moves a fact to the trash, from where it can be restored. PROFILE facts are read with every message.
 */
class FactStore(private val file: File) {
    enum class Kind { PROFILE, FACT }
    data class Version(val text: String, val at: Long)
    data class Fact(val id: String, val text: String, val kind: Kind, val created: Long, val updated: Long,
                    val history: List<Version> = emptyList(), val trashed: Boolean = false, val source: String = "chat")

    private var facts: MutableList<Fact>? = null

    @Synchronized fun all(includeTrashed: Boolean = false): List<Fact> = load().filter { includeTrashed || !it.trashed }
    @Synchronized fun profile(): List<Fact> = all().filter { it.kind == Kind.PROFILE }

    /** Adds a fact unless it is a secret or already known (same words); returns the stored fact. */
    @Synchronized fun add(text: String, kind: Kind, source: String = "chat", now: Long = System.currentTimeMillis()): Fact? {
        val clean = text.trim()
        if (clean.isEmpty() || SecretFilter.isSecret(clean)) return null
        load().firstOrNull { !it.trashed && same(it.text, clean) }?.let { return it }
        val fact = Fact(UUID.randomUUID().toString(), clean, kind, now, now, source = source)
        load() += fact
        save()
        return fact
    }

    /** New wording for a fact; the old wording stays in its history ("was …, now …"). */
    @Synchronized fun update(id: String, text: String, source: String = "chat", now: Long = System.currentTimeMillis()): Fact? {
        val clean = text.trim()
        if (clean.isEmpty() || SecretFilter.isSecret(clean)) return null
        val list = load()
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return null
        val old = list[i]
        if (same(old.text, clean)) return old
        list[i] = old.copy(text = clean, updated = now, history = old.history + Version(old.text, old.updated), source = source)
        save()
        return list[i]
    }

    @Synchronized fun setKind(id: String, kind: Kind, now: Long = System.currentTimeMillis()): Boolean = change(id) { it.copy(kind = kind, updated = now) }
    @Synchronized fun trash(id: String, now: Long = System.currentTimeMillis()): Boolean = change(id) { it.copy(trashed = true, updated = now) }
    @Synchronized fun restore(id: String, now: Long = System.currentTimeMillis()): Boolean = change(id) { it.copy(trashed = false, updated = now) }

    @Synchronized fun toJson(): JSONArray = JSONArray().apply { load().forEach { put(encode(it)) } }

    /** Restores from a backup without losing anything on either side; returns how many facts changed. */
    @Synchronized fun mergeFrom(array: JSONArray): Int {
        val list = load()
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
        if (changed > 0) save()
        return changed
    }

    private fun change(id: String, edit: (Fact) -> Fact): Boolean {
        val list = load()
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return false
        list[i] = edit(list[i])
        save()
        return true
    }

    private fun same(a: String, b: String) = TextIndex.normalize(a).trim() == TextIndex.normalize(b).trim()

    private fun load(): MutableList<Fact> = facts ?: run {
        val read = if (file.exists()) runCatching {
            val array = JSONArray(file.readText())
            (0 until array.length()).mapNotNull { runCatching { decode(array.getJSONObject(it)) }.getOrNull() }
        }.getOrElse {
            file.copyTo(File(file.path + ".damaged-" + System.currentTimeMillis()), overwrite = true) // never discard
            emptyList()
        } else emptyList()
        read.toMutableList().also { facts = it }
    }

    private fun save() {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(toJsonUnlocked().toString())
        // Replaced in one step; if that fails the old file stays whole and the error is reported (never half-written).
        java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            java.nio.file.StandardCopyOption.ATOMIC_MOVE)
    }

    private fun toJsonUnlocked() = JSONArray().apply { (facts ?: emptyList()).forEach { put(encode(it)) } }

    companion object {
        fun encode(f: Fact): JSONObject = JSONObject().put("id", f.id).put("text", f.text).put("kind", f.kind.name)
            .put("created", f.created).put("updated", f.updated).put("trashed", f.trashed).put("source", f.source)
            .put("history", JSONArray().apply { f.history.forEach { put(JSONObject().put("text", it.text).put("at", it.at)) } })

        fun decode(o: JSONObject): Fact {
            val h = o.optJSONArray("history") ?: JSONArray()
            return Fact(o.getString("id"), o.getString("text"),
                runCatching { Kind.valueOf(o.optString("kind")) }.getOrDefault(Kind.FACT),
                o.optLong("created"), o.optLong("updated"),
                (0 until h.length()).map { Version(h.getJSONObject(it).getString("text"), h.getJSONObject(it).optLong("at")) },
                o.optBoolean("trashed"), o.optString("source", "chat"))
        }
    }
}
