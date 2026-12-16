package org.ecangi.agent.iaaa.deepmemory

import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FactRowsTest {
    @get:Rule val tmp = TemporaryFolder()

    private class MapTable : FactTable {
        val rows = LinkedHashMap<String, String>()
        var done = false
        var writes = 0
        var lastUpserts = 0
        var failNext = false
        override fun migrated() = done
        override fun forEachBody(each: (String) -> Unit) = rows.values.toList().forEach(each)
        override fun write(upserts: Map<String, String>, removed: Collection<String>, markMigrated: Boolean) {
            if (failNext) { failNext = false; throw IOException("disk full") }
            writes++; lastUpserts = upserts.size
            rows.putAll(upserts); removed.forEach { rows.remove(it) }
            if (markMigrated) done = true
        }
    }

    private fun store(table: FactTable, legacy: () -> List<FactStore.Fact> = { emptyList() }) =
        FactStore(File(tmp.root, "facts.json"), RowFactBackend(table, legacy))

    @Test fun factsSurviveAReopenAndOnlyChangedRowsAreWritten() {
        val table = MapTable()
        val a = store(table)
        val first = a.add("lives in Beirut", FactStore.Kind.PROFILE, status = FactStore.Status.CONFIRMED)!!
        a.add("likes tea", FactStore.Kind.FACT)
        assertEquals(1, table.lastUpserts)
        a.trash(first.id)
        assertEquals(1, table.lastUpserts)
        val b = store(table)
        assertEquals(2, b.all(includeTrashed = true).size)
        assertEquals(1, b.all().size)
        assertTrue(b.all(includeTrashed = true).first { it.id == first.id }.trashed)
    }

    @Test fun anUpdateKeepsTheOldWordingInHistory() {
        val table = MapTable()
        val a = store(table)
        val f = a.add("works at A", FactStore.Kind.FACT)!!
        a.update(f.id, "works at B")
        val back = store(table).all().single()
        assertEquals("works at B", back.text)
        assertEquals(listOf("works at A"), back.history.map { it.text })
    }

    @Test fun aFailedWriteLeavesBothTheViewAndTheRowsUnchanged() {
        val table = MapTable()
        val a = store(table)
        a.add("one", FactStore.Kind.FACT)
        table.failNext = true
        assertNull(a.add("two", FactStore.Kind.FACT))
        assertEquals(1, a.all().size)
        assertEquals(1, store(table).all().size)
    }

    @Test fun theOldFileIsImportedOnceInOneStepAndNotAgain() {
        val old = FactStore.Fact("id-1", "old fact", FactStore.Kind.FACT, 1L, 1L)
        val table = MapTable()
        var reads = 0
        val s = store(table) { reads++; listOf(old) }
        assertEquals(listOf("old fact"), s.all().map { it.text })
        assertTrue(table.done)
        assertEquals(1, table.writes)
        store(table) { reads++; emptyList() }.all()
        assertEquals(1, reads)
    }

    @Test fun anUnreadableOldFileStopsTheImportAndWritesNothing() {
        val table = MapTable()
        val s = store(table) { throw SecureJson.Damaged("old file broken") }
        assertTrue(s.all().isEmpty())
        assertNotNull(s.damaged)
        assertNull(s.add("new", FactStore.Kind.FACT))
        assertFalse(table.done)
        assertEquals(0, table.writes)
    }

    @Test fun anUnavailableDatabaseReadsNothingAndWritesNothing() {
        val s = FactStore(File(tmp.root, "facts.json"), UnavailableFactBackend("closed"))
        assertTrue(s.all().isEmpty())
        assertFalse(s.healthy())
        assertNull(s.add("x", FactStore.Kind.FACT))
    }

    @Test fun backupAndRestoreWorkThroughTheSameApi() {
        val table = MapTable()
        val a = store(table)
        a.add("likes tea", FactStore.Kind.FACT)
        val json = a.toJson()
        val other = store(MapTable())
        assertEquals(1, other.mergeFrom(json))
        assertEquals(0, other.mergeFrom(json))
        assertEquals("likes tea", other.all().single().text)
    }

    @Test fun aNewFactIsNotAddedTwice() {
        val table = MapTable()
        val a = store(table)
        a.add("likes tea", FactStore.Kind.FACT)
        a.add("Likes tea", FactStore.Kind.FACT)
        assertEquals(1, table.rows.size)
    }
}
