package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.StorageRecovery
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * Where [FactStore] keeps its facts, reached only by the questions it asks (a fact by id, the facts with the same
 * words, the profile, the best matches …) so a store of a million facts is never loaded whole. Every method throws
 * [SecureJson.Damaged] when the facts cannot be read now; nothing is then overwritten.
 */
interface FactBackend {
    val damaged: String?
    fun healthy(): Boolean
    /** Facts answering [by] for [value], oldest first (see [FactIndex]). */
    fun matching(by: FactIndex, value: String): List<FactStore.Fact>
    fun byId(id: String): FactStore.Fact? = matching(FactIndex.ID, id).firstOrNull()
    /** Facts whose normalized words equal [norm], trashed or not. */
    fun withNorm(norm: String): List<FactStore.Fact> = matching(FactIndex.NORM, norm)
    fun search(match: String, limit: Int): List<FactStore.Fact>
    fun count(): Long
    fun scan(each: (FactStore.Fact) -> Unit)
    /** Atomic: all of it or none of it. */
    fun write(upserts: List<FactStore.Fact>, removed: List<String>)
}

/** The questions a backend answers; each is also a column of the rows (see [FactTable]). */
enum class FactIndex(val where: String) {
    ID("id = ?"), NORM("norm = ?"), SLOT("slot = ? AND slot <> ''"), DOUBTS("contradicts = ? AND contradicts <> ''"),
    PROFILE("kind = 'PROFILE' AND trashed = 0 AND ? = ''"), SLOTTED("slot <> '' AND ? = ''")
}

/** The single encrypted file of the first versions, kept whole in memory (small stores only). */
class FileFactBackend(private val file: File) : FactBackend {
    @Volatile override var damaged: String? = null
        private set
    private var facts: List<FactStore.Fact>? = null

    @Synchronized private fun load(): List<FactStore.Fact> = facts ?: run {
        var read = emptyList<FactStore.Fact>()
        try {
            SecureJson.read(file) { text ->
                val t = text.trim()
                // v2 file: {"version":2,"facts":[…]}; v1: a plain array (migrated on the next write).
                val legacyLocalFile = !t.startsWith("{")
                val array = if (legacyLocalFile) JSONArray(t) else JSONObject(t).getJSONArray("facts")
                read = (0 until array.length()).mapNotNull {
                    runCatching { FactStore.decode(array.getJSONObject(it), legacyLocalFile) }.getOrNull()
                }
            }
        } catch (e: SecureJson.Damaged) {
            // Nothing is overwritten (SecureJson refuses), nothing is cached: the next read tries again.
            if (damaged == null) {
                val copy = File(file.path + ".damaged-" + StorageRecovery.freeTime(file, ".damaged-"))
                runCatching { file.copyTo(copy) }
            }
            damaged = file.name
            throw e
        }
        damaged = null
        read.also { facts = it }
    }

    override fun healthy(): Boolean = runCatching { load() }.isSuccess && damaged == null
    override fun matching(by: FactIndex, value: String): List<FactStore.Fact> = load().filter {
        when (by) {
            FactIndex.ID -> it.id == value
            FactIndex.NORM -> FactStore.norm(it.text) == value
            FactIndex.SLOT -> value.isNotEmpty() && it.slot == value
            FactIndex.DOUBTS -> value.isNotEmpty() && it.contradicts == value
            FactIndex.PROFILE -> it.kind == FactStore.Kind.PROFILE && !it.trashed
            FactIndex.SLOTTED -> it.slot.isNotEmpty()
        }
    }
    override fun count() = load().size.toLong()
    override fun scan(each: (FactStore.Fact) -> Unit) = load().forEach(each)
    override fun search(match: String, limit: Int): List<FactStore.Fact> {
        val words = Regex("\"([^\"]+)\"").findAll(match).map { it.groupValues[1] }.toSet()
        return load().filter { f -> !f.trashed && ArchiveQuery.words(f.text).any { it in words } }.take(limit)
    }

    /** Only publish staged facts after the encrypted file is committed; a failed write leaves the view intact. */
    @Synchronized override fun write(upserts: List<FactStore.Fact>, removed: List<String>) {
        val before = load()
        val byId = upserts.associateBy { it.id }
        val gone = removed.toSet()
        val known = before.mapTo(HashSet()) { it.id }
        val staged = before.filter { it.id !in gone }.map { byId[it.id] ?: it } + upserts.filter { it.id !in known }
        val payload = JSONArray().apply { staged.forEach { put(FactStore.encode(it)) } }
        SecureJson.write(file, JSONObject().put("version", FactStore.SCHEMA).put("facts", payload).toString())
        facts = staged
    }
}

/** One fact as the rows hold it: the whole fact as JSON, plus the columns the questions are asked of. */
class FactRow(private val fact: FactStore.Fact) {
    val id get() = fact.id
    val norm get() = FactStore.norm(fact.text)
    val slot get() = fact.slot
    val contradicts get() = fact.contradicts
    val kind get() = fact.kind.name
    val trashed get() = fact.trashed
    val tokens get() = ArchiveQuery.words(fact.text).joinToString(" ")
    val body get() = FactStore.encode(fact).toString()

    companion object {
        fun of(f: FactStore.Fact) = FactRow(f)
    }
}

/** The rows themselves, whatever holds them (SQLCipher on the phone, a map in tests). */
interface FactTable {
    /** True once the facts of the old single file were copied in: from then on this table is the only truth. */
    fun migrated(): Boolean
    /** Bodies in the order they were first stored. */
    fun bodies(by: FactIndex, value: String): List<String>
    fun forEachBody(each: (String) -> Unit)
    /** Live facts matching a full-text [match], best first. */
    fun search(match: String, limit: Int): List<String>
    fun count(): Long
    /** One atomic step; [markMigrated] is set in the same step as the imported rows. */
    fun write(upserts: List<FactRow>, removed: Collection<String>, markMigrated: Boolean)
}

/**
 * Row-per-fact backend. The first time, the facts of the old file are imported in ONE atomic step together with the
 * "migrated" mark; the old file is left untouched (nothing is deleted), so an interrupted import simply starts over.
 */
class RowFactBackend(
    private val table: FactTable,
    private val legacy: () -> List<FactStore.Fact>,
    private val keyPresent: () -> Boolean = { true },
) : FactBackend {
    @Volatile override var damaged: String? = null
        private set

    /** A malformed authoritative row must not turn into an absent fact or permit a later write. */
    @Volatile private var malformedRow = false

    /** Runs [step] on the table after the one-time import; an unreadable table is reported, never emptied. */
    private fun <T> rows(step: () -> T): T = try {
        if (!keyPresent()) throw SecureJson.Damaged("the memory key is not available")
        if (malformedRow) throw SecureJson.Damaged("facts database contains an unreadable row")
        if (!table.migrated()) table.write(legacy().map(FactRow::of), emptyList(), markMigrated = true)
        step().also { damaged = null }
    } catch (e: SecureJson.Damaged) {
        damaged = "facts database"
        throw e
    }

    private fun decoded(body: String): FactStore.Fact = try {
        FactStore.decode(JSONObject(body))
    } catch (_: Exception) {
        malformedRow = true
        throw SecureJson.Damaged("facts database contains an unreadable row")
    }

    override fun healthy(): Boolean = runCatching { rows { true } }.getOrDefault(false)
    override fun matching(by: FactIndex, value: String) = rows { table.bodies(by, value).map(::decoded) }
    override fun count() = rows { table.count() }
    override fun search(match: String, limit: Int) = rows { table.search(match, limit).map(::decoded) }
    override fun scan(each: (FactStore.Fact) -> Unit) = rows { table.forEachBody { body -> each(decoded(body)) } }

    override fun write(upserts: List<FactStore.Fact>, removed: List<String>) =
        rows { table.write(upserts.map(FactRow::of), removed, markMigrated = false) }
}

/** After the move to rows the database cannot be opened right now: nothing is read, nothing is written. */
class UnavailableFactBackend(private val why: String) : FactBackend {
    override val damaged: String? = "facts database"
    private fun no(): Nothing = throw SecureJson.Damaged(why)
    override fun healthy() = false
    override fun matching(by: FactIndex, value: String) = no()
    override fun search(match: String, limit: Int) = no()
    override fun count() = no()
    override fun scan(each: (FactStore.Fact) -> Unit) = no()
    override fun write(upserts: List<FactStore.Fact>, removed: List<String>) = no()
}
