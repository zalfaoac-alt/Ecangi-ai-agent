package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SqlArchiveTest {
    private class Port : SqlPort {
        val executed = ArrayList<Pair<String, List<Any?>>>()
        val asked = ArrayList<Pair<String, List<String>>>()
        var answer: (String) -> List<List<Any?>> = { emptyList() }
        var inTransaction = 0
        override fun exec(sql: String, args: Array<Any?>) { executed += sql to args.toList() }
        override fun query(sql: String, args: Array<String>): List<List<Any?>> {
            asked += sql to args.toList()
            return answer(sql)
        }
        override fun <T> transaction(block: () -> T): T { inTransaction++; return block() }
    }

    @Test fun marksAreReadAsSessionToPosition() {
        val port = Port().apply { answer = { listOf(listOf("a", 5L), listOf("b", 9L)) } }
        assertEquals(mapOf("a" to 5L, "b" to 9L), SqlArchive(port).marks())
    }

    @Test fun addingRowsAndMarksHappensInOneTransactionAndIndexesNewRowsOnly() {
        val port = Port().apply {
            var n = 0
            answer = { listOf(listOf(if (n++ == 0) 1L else 0L, 42L)) }
        }
        SqlArchive(port).add(
            listOf(ArchiveIndex.Row("r1", "quasar budget"), ArchiveIndex.Row("r2", "quasar budget")),
            mapOf("s" to 7L),
        )
        assertEquals(1, port.inTransaction)
        val fts = port.executed.filter { it.first.startsWith("INSERT INTO fts") }
        assertEquals(1, fts.size)
        assertEquals(42L, fts[0].second[0])
        assertEquals("quasar budget", fts[0].second[1])
        assertTrue(port.executed.any {
            it.first.startsWith("INSERT OR REPLACE INTO marks") && it.second == listOf("s", 7L)
        })
    }

    @Test fun anInsertWithNoResultRowIndexesNothing() {
        val port = Port()
        SqlArchive(port).add(listOf(ArchiveIndex.Row("r", "text")), emptyMap())
        assertTrue(port.executed.none { it.first.startsWith("INSERT INTO fts") })
    }

    @Test fun searchPassesTheMatchAndLimitAndMapsRows() {
        val port = Port().apply { answer = { listOf(listOf("chat:1:2", "hello")) } }
        val rows = SqlArchive(port).search("\"a\" OR \"b\"", 300)
        assertEquals(listOf("chat:1:2" to "hello"), rows.map { it.ref to it.text })
        assertEquals(listOf("\"a\" OR \"b\"", "300"), port.asked.single().second)
    }

    @Test fun removingAChatClearsItsWordsRowsAndMarkInOneTransaction() {
        val port = Port()
        SqlArchive(port).remove("s1")
        assertEquals(1, port.inTransaction)
        assertEquals(listOf("DELETE FROM fts", "DELETE FROM items", "DELETE FROM marks"),
            port.executed.map { it.first.split(" ").take(3).joinToString(" ") })
        assertEquals(listOf("chat:s1:", "chat:s1;"), port.executed[0].second)
        assertEquals(port.executed[0].second, port.executed[1].second)
        assertEquals(listOf("s1"), port.executed[2].second)
        assertTrue("chat:s1:99" >= "chat:s1:" && "chat:s1:99" < "chat:s1;")
        assertFalse("chat:s11:99" >= "chat:s1:" && "chat:s11:99" < "chat:s1;")
    }

    @Test fun countReadsTheFirstCellAndDefaultsToZero() {
        assertEquals(0L, SqlArchive(Port()).count())
        assertEquals(12L, SqlArchive(Port().apply { answer = { listOf(listOf(12L)) } }).count())
    }

    @Test fun documentFrequencyAsksOnlyForGivenWordsAndSkipsTheQueryForNone() {
        val port = Port().apply { answer = { listOf(listOf("quasar", 3L)) } }
        val archive = SqlArchive(port)
        assertEquals(emptyMap<String, Long>(), archive.docFrequency(emptyList()))
        assertTrue(port.asked.isEmpty())
        assertEquals(mapOf("quasar" to 3L), archive.docFrequency(listOf("quasar", "budget")))
        assertEquals(listOf("quasar", "budget"), port.asked.single().second)
    }
}
