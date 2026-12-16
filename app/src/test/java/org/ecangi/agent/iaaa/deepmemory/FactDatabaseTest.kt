package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FactDatabaseTest {
    @Test fun cachedCountDoesNotScanTheMillionRowsAndStreamingDoesNotMaterializeAList() {
        var queries = 0
        var streams = 0
        val port = object : SqlPort {
            override fun exec(sql: String, args: Array<Any?>) = error("Read-only fixture")
            override fun query(sql: String, args: Array<String>): List<List<Any?>> {
                queries++
                assertEquals("SELECT v FROM meta WHERE k = 'count'",sql)
                return listOf(listOf("1000000"))
            }
            override fun stream(sql: String, args: Array<String>, each: (List<Any?>) -> Unit) {
                streams++
                assertEquals("SELECT body FROM facts ORDER BY seq",sql)
                each(listOf("first")); each(listOf("second"))
            }
            override fun <T> transaction(block: () -> T): T = error("Read-only fixture")
        }
        val table = SqlFactTable(port)
        assertEquals(1_000_000L,table.count())
        val bodies = mutableListOf<String>()
        table.forEachBody { bodies += it }
        assertEquals(listOf("first","second"),bodies)
        assertEquals(1,queries)
        assertEquals(1,streams)
    }

    @Test fun searchBindsTheQueryAndLimitAndFiltersTrashedRows() {
        val port = object : SqlPort {
            override fun exec(sql: String, args: Array<Any?>) = error("Read-only fixture")
            override fun query(sql: String, args: Array<String>): List<List<Any?>> {
                assertTrue(sql.contains("facts.trashed = 0"))
                assertTrue(sql.contains("fts MATCH ?"))
                assertTrue(sql.contains("LIMIT ?"))
                assertEquals(listOf("\"quasar\"","17"),args.toList())
                return listOf(listOf("body"))
            }
            override fun <T> transaction(block: () -> T): T = error("Read-only fixture")
        }
        assertEquals(listOf("body"),SqlFactTable(port).search("\"quasar\"",17))
    }
}
