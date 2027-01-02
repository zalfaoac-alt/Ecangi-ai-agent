package org.ecangi.agent.iaaa.skills

import android.content.Context
import org.ecangi.agent.iaaa.StorageRecovery
import org.ecangi.agent.iaaa.deepmemory.BackupSecretValues
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * A way of doing a kind of work that really worked. It is written only after the work was checked and found finished,
 * is on trial until it worked again, and is put aside by itself when it failed twice in a row.
 * Steps that were changed are a new way that has still to prove itself: they inherit no success. He reads them all
 * and deletes any of them.
 */
data class Skill(val id: String, val title: String, val whenToUse: String, val steps: List<String>,
    val avoid: List<String> = emptyList(),
                 val made: Long = 0, val used: Long = 0, val worked: Int = 1, val failed: Int = 0,
                 /** Counts from 1 and goes up when the way itself changes; what earlier wordings did is kept apart. */
                 val version: Int = 1, val workedBefore: Int = 0, val failedBefore: Int = 0,
                 /** Failures since it last worked. */
                 val failedInARow: Int = 0) {
    enum class State { TRIAL, PROVEN, ASIDE }

    val state: State get() = when {
        failedInARow >= FAILURES -> State.ASIDE
        worked >= PROOFS -> State.PROVEN
        else -> State.TRIAL
    }

    private companion object { const val PROOFS = 2; const val FAILURES = 2 }
}

class SkillStore(private val file: File) {
    private val lock = StorageRecovery.lockOf(file)

    /** Throws when they cannot be read: they are never shown as empty by mistake. */
    fun all(): List<Skill> = synchronized(lock) {
        var out = emptyList<Skill>()
        SecureJson.read(file) { out = decode(JSONArray(it)) }
        out
    }

    private fun write(all: List<Skill>) = SecureJson.write(file, encode(all).toString())

    /** A new way, or a better wording of one that is known ([known] = its id). Other steps begin their own count. */
    fun keep(known: String?, written: Skill, now: Long = System.currentTimeMillis()): Skill? = synchronized(lock) {
        val new = clean(written)
        if (new.title.isEmpty() || new.whenToUse.isEmpty() || new.steps.isEmpty()) return null
        val all = all()
        val old = all.firstOrNull { it.id == known }
        val named = old?.copy(title = new.title, whenToUse = new.whenToUse, avoid = new.avoid, used = now)
        val kept = (if (named == null || named.steps == new.steps) named else
            named.copy(steps = new.steps, worked = 1, failed = 0, failedInARow = 0,
            version = named.version + 1, workedBefore = named.workedBefore + named.worked, failedBefore =
                named.failedBefore + named.failed))
            ?: new.copy(id = UUID.randomUUID().toString(), made = now, used = now, worked = 1, failed = 0)
        write(all.filterNot { it.id == kept.id } + kept)
        kept
    }

    /** What became of work that followed these ways. */
    fun outcome(ids: Set<String>, worked: Boolean, now: Long = System.currentTimeMillis()): Unit = synchronized(lock) {
        val all = all()
        if (all.none { it.id in ids }) return
        write(all.map { if (it.id !in ids) it else if (worked) it.copy(worked = it.worked + 1, failedInARow = 0, used =
            now)
            else it.copy(failed = it.failed + 1, failedInARow = it.failedInARow + 1, used = now) })
    }

    fun delete(id: String): Boolean = synchronized(lock) {
        val all = all()
        all.any { it.id == id }.also { if (it) write(all.filterNot { s -> s.id == id }) }
    }

    fun clear() = synchronized(lock) { if (all().isNotEmpty()) write(emptyList()) }

    /** A restore adds what this phone lacks and changes nothing that is here. */
    fun mergeFrom(other: List<Skill>): Int = synchronized(lock) {
        val mine = all()
        val ids = mine.mapTo(HashSet()) { it.id }
        val more = other.filter { ids.add(it.id) }
        if (more.isNotEmpty()) write(mine + more)
        more.size
    }

    companion object {
        const val FILE_NAME = "skills.json"
        fun of(context: Context): SkillStore {
            DeviceKey.init(context)
            return SkillStore(File(context.filesDir, FILE_NAME))
        }

        private val GAPS = Regex("\\s+")
        private fun clean(text: String) = BackupSecretValues.text(GAPS.replace(text, " ").trim())
        private fun clean(s: Skill) = s.copy(title = clean(s.title), whenToUse = clean(s.whenToUse),
            steps = s.steps.map(::clean).filter { it.isNotEmpty() }, avoid = s.avoid.map(::clean)
                .filter { it.isNotEmpty() })

        fun encode(all: List<Skill>): JSONArray = JSONArray(all.map { s ->
            JSONObject().put("id", s.id).put("title", s.title).put("when", s.whenToUse).put("steps", JSONArray(s.steps))
                .put("avoid", JSONArray(s.avoid)).put("made", s.made).put("used", s.used).put("worked", s.worked).put(
                    "failed", s.failed)
                .put("version", s.version).put("workedBefore", s.workedBefore).put("failedBefore", s.failedBefore).put(
                    "failedInARow", s.failedInARow)
        })

        /** Throws on anything malformed (a damaged file or backup is never half read). */
        fun decode(rows: JSONArray): List<Skill> = (0 until rows.length()).map { i ->
            val o = rows.getJSONObject(i)
            fun words(name: String) = o.getJSONArray(name).let { a -> (0 until a.length()).map { a.getString(it) } }
            clean(Skill(o.getString("id"), o.getString("title"), o.getString("when"), words("steps"), words("avoid"),
                o.getLong("made"), o.getLong("used"), o.getInt("worked"), o.getInt("failed"),
                o.optInt("version", 1), o.optInt("workedBefore"), o.optInt("failedBefore"), o.optInt("failedInARow")))
        }.also { all ->
            require(all.all { it.id.isNotBlank() && it.worked >= 0 && it.failed >= 0 } && all.distinctBy { it.id }
                .size == all.size) { "invalid skill" }
        }
    }
}
