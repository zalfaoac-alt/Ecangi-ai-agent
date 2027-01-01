package org.ecangi.agent.iaaa.diag

import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DatabaseCheckTest {
    private val results = DatabaseCheck.run(listOf(DatabaseCheck.Source("facts") { listOf("ok") },
        DatabaseCheck.Source("memory and chats") { listOf("*** in database main *** Page 7 is never used",
        "record does not open: projects.json") },
        DatabaseCheck.Source("search index") { throw SecureJson.Damaged("key") }))

    @Test fun `whole, damaged and unreadable are three different answers`() {
        assertEquals(listOf(DatabaseCheck.State.OK, DatabaseCheck.State.DAMAGED, DatabaseCheck.State.UNAVAILABLE),
            results.map { it.state })
        assertEquals("database of facts: OK", DatabaseCheck.line(results[0]))
    }

    @Test fun `damage is serious and confirmed, a database that did not open is not called whole`() {
        val found = DatabaseCheck.incidents(results)
        assertEquals(listOf(Incident.Severity.P1 to Incident.Cause.CONFIRMED,
            Incident.Severity.P2 to Incident.Cause.UNKNOWN),
            found.map { it.severity to it.cause })
        assertTrue(found[0].evidence.any { "projects.json" in it })
        assertEquals("only the whole one is proven", 1, DatabaseCheck.proven(results).size)
        assertTrue(found.none { it.fingerprint in DatabaseCheck.proven(results) })
    }

    @Test fun `the same database read whole later proves the end of its incident`() {
        val later = DatabaseCheck.run(listOf(DatabaseCheck.Source("memory and chats") { emptyList() }))
        assertEquals(setOf(DatabaseCheck.incidents(results).first().fingerprint), DatabaseCheck.proven(later))
    }
}
