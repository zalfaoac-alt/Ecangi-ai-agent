package org.ecangi.agent.iaaa.deepmemory

/**
 * Where [FactStore] keeps its facts when it is not the single encrypted file: one row per fact, so a change
 * writes only the facts that changed. [readAll] throws [SecureJson.Damaged] when the rows cannot be read now
 * (nothing is then overwritten); [write] is atomic: all of it or none of it.
 */
interface FactBackend {
    fun readAll(): List<FactStore.Fact>
    fun write(upserts: List<FactStore.Fact>, removed: List<String>)
}

/** The rows themselves, whatever holds them (SQLCipher on the phone, a map in tests). */
interface FactTable {
    /** True once the facts of the old single file were copied in: from then on this table is the only truth. */
    fun migrated(): Boolean
    fun forEachBody(each: (String) -> Unit)
    /** One atomic step; [markMigrated] is set in the same step as the imported rows. */
    fun write(upserts: Map<String, String>, removed: Collection<String>, markMigrated: Boolean)
}

/**
 * Row-per-fact backend. The first time, the facts of the old file are imported in ONE atomic step together with the
 * "migrated" mark; the old file is left untouched (nothing is deleted), so an interrupted import simply starts over.
 */
class RowFactBackend(private val table: FactTable, private val legacy: () -> List<FactStore.Fact>) : FactBackend {
    override fun readAll(): List<FactStore.Fact> {
        if (!table.migrated()) {
            val old = legacy()
            table.write(old.associate { it.id to FactStore.encode(it).toString() }, emptyList(), markMigrated = true)
        }
        val out = ArrayList<FactStore.Fact>()
        table.forEachBody { body ->
            runCatching { FactStore.decode(org.json.JSONObject(body)) }.getOrNull()?.let(out::add)
        }
        return out
    }

    override fun write(upserts: List<FactStore.Fact>, removed: List<String>) =
        table.write(upserts.associate { it.id to FactStore.encode(it).toString() }, removed, markMigrated = false)
}

/** After the move to rows the database cannot be opened right now: nothing is read, nothing is written. */
class UnavailableFactBackend(private val why: String) : FactBackend {
    override fun readAll(): List<FactStore.Fact> = throw SecureJson.Damaged(why)
    override fun write(upserts: List<FactStore.Fact>, removed: List<String>) = throw SecureJson.Damaged(why)
}
