package org.ecangi.agent.iaaa.diag

import android.content.Context
import org.ecangi.agent.iaaa.deepmemory.ArchiveHolder
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.FactDatabase
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.deepmemory.SqlArchive
import org.ecangi.agent.iaaa.deepmemory.SqliteVault

/**
 * Reads the databases through once a day, the way SQLite itself proves that a file is whole, and opens every sealed
 * record. It only reads: a damaged database is reported, never repaired or replaced from here.
 */
internal object DatabaseCheck {
    const val RULE = "database-check"

    enum class State { OK, DAMAGED, UNAVAILABLE }

    /** [found] is SQLite's own words or the name of a record, never what is in it. */
    data class Result(val database: String, val state: State, val found: List<String> = emptyList())

    /** One database: [look] returns what is wrong with it, or throws when it cannot be read now. */
    class Source(val name: String, val look: () -> List<String>)

    fun sources(context: Context): List<Source> = listOfNotNull(
        Source("memory and chats") {
            val vault = SecureJson.vault
            if (vault == null) error(if (SecureJson.vaultDamaged) "damaged when opened" else "not open")
            (vault as? SqliteVault)?.integrity().orEmpty() + vault.names().sorted().filterNot { opens { vault.load(it)?.body } }
                .map { "record does not open: $it" }
        },
        if (!FactDatabase.databaseEvidence(context.noBackupFilesDir)) null else Source("facts") {
            FactDatabase.integrity(context.noBackupFilesDir, requireNotNull(DeviceKey.get()) { "phone key unavailable" })
        },
        (ArchiveHolder.get(context) as? SqlArchive)?.let { Source("search index", it::integrity) }
    )

    private fun opens(body: () -> ByteArray?): Boolean =
        try { body()?.let(SecureJson::decode); true } catch (_: SecureJson.Damaged) { false }

    fun run(sources: List<Source>): List<Result> = sources.map { source ->
        try {
            val wrong = source.look().filter { !it.equals("ok", ignoreCase = true) }
            Result(source.name, if (wrong.isEmpty()) State.OK else State.DAMAGED, wrong.take(MOST))
        } catch (e: Exception) {
            Result(source.name, State.UNAVAILABLE, listOf(e.javaClass.simpleName))
        }
    }

    fun incidents(results: List<Result>): List<Incident> = results.filter { it.state != State.OK }.map { r ->
        val damaged = r.state == State.DAMAGED
        Incident(fingerprint(r.database), "storage", RULE, if (damaged) Incident.Severity.P1 else Incident.Severity.P2,
            "The database of ${r.database} " + if (damaged) "is damaged" else "could not be checked",
            "SQLite reads the whole file without a fault and every record opens", "${r.state}: ${r.found.size} findings",
            r.found, if (damaged) Incident.Cause.CONFIRMED else Incident.Cause.UNKNOWN)
    }

    /** A later check that read the same database through and found it whole. */
    fun proven(results: List<Result>): Set<String> =
        results.filter { it.state == State.OK }.map { fingerprint(it.database) }.toSet()

    fun line(r: Result): String = "database of ${r.database}: ${r.state}" + if (r.found.isEmpty()) "" else " (${r.found.first()})"

    private fun fingerprint(database: String) = Incident.fingerprint("storage", RULE, code = database)
    private const val MOST = 8
}
