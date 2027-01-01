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

/** In-memory rows that answer the table's questions the way the SQL does (insertion order kept). */
class MapTable : FactTable {
    val rows = LinkedHashMap<String, FactRow>()
    var done = false
    var writes = 0
    var lastUpserts = 0
    var failNext = false
    override fun migrated() = done
    override fun bodies(by: FactIndex, value: String): List<String> = rows.values.filter {
        when (by) {
            FactIndex.ID -> it.id == value
            FactIndex.NORM -> it.norm == value
            FactIndex.SLOT -> it.slot == value && value.isNotEmpty()
            FactIndex.DOUBTS -> it.contradicts == value && value.isNotEmpty()
            FactIndex.PROFILE -> it.kind == "PROFILE" && !it.trashed
            FactIndex.SLOTTED -> it.slot.isNotEmpty()
        }
    }.map { it.body }
    override fun forEachBody(each: (String) -> Unit) = rows.values.map { it.body }.forEach(each)
    override fun search(match: String, limit: Int): List<String> {
        val words = Regex("\"([^\"]+)\"").findAll(match).map { it.groupValues[1] }.toSet()
        val hits = rows.values.filter { !it.trashed && it.tokens.split(" ").any { t -> t in words } }
        return hits.take(limit).map { it.body }
    }
    override fun count() = rows.size.toLong()
    override fun write(upserts: List<FactRow>, removed: Collection<String>, markMigrated: Boolean) {
        if (failNext) { failNext = false; throw IOException("disk full") }
        writes++; lastUpserts = upserts.size
        upserts.forEach { rows[it.id] = it }
        removed.forEach { rows.remove(it) }
        if (markMigrated) done = true
    }
}

class FactRowsTest {
    @get:Rule val tmp = TemporaryFolder()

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
        assertEquals(2L, b.count())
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
        assertFalse(s.healthy())
        assertNull(s.add("new", FactStore.Kind.FACT))
        assertFalse(table.done)
        assertEquals(0, table.writes)
    }

    @Test fun anUnavailableDatabaseReadsNothingAndWritesNothing() {
        val s = FactStore(File(tmp.root, "facts.json"), UnavailableFactBackend("closed"))
        assertTrue(s.all().isEmpty())
        assertFalse(s.healthy())
        assertNotNull(s.damaged)
        assertNull(s.add("x", FactStore.Kind.FACT))
        assertNull(s.update("x", "y"))
        assertFalse(s.trash("x"))
        assertEquals(0L, s.count())
        assertTrue(s.working("anything").isEmpty())
        assertFalse(s.deletedByOwner("x"))
    }

    @Test fun backupAndRestoreWorkThroughTheSameApi() {
        val a = store(MapTable())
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

    @Test fun aLargeStoreShowsAQuestionOnlyWhatItNeeds() {
        val table = MapTable()
        val s = store(table)
        s.upsertSlot("residence", "lives in Beirut", FactStore.Kind.PROFILE)
        val many = (1..FactStore.WHOLE_STORE + 50).map {
            FactStore.Fact("f$it", "filler number$it text", FactStore.Kind.FACT, 1L, 1L)
        }
        table.write(many.map(FactRow::of), emptyList(), markMigrated = false)
        s.add("owns a quasar telescope", FactStore.Kind.FACT)
        val seen = s.working("quasar telescope").map { it.text }
        assertTrue("owns a quasar telescope" in seen)
        assertTrue("lives in Beirut" in seen)
        assertTrue(seen.size < 10)
    }

    @Test fun profileAndLookupByIdUseTheirOwnQuestions() {
        val s = store(MapTable())
        val p = s.add("name is Ignacio", FactStore.Kind.PROFILE)!!
        s.add("likes tea", FactStore.Kind.FACT)
        assertEquals(listOf(p.id), s.profile().map { it.id })
        assertEquals("name is Ignacio", s.get(p.id)!!.text)
        assertNull(s.get("missing"))
    }

    @Test fun aDoubtIsSettledByTheOwnersCorrection() {
        val s = store(MapTable())
        val f = s.upsertSlot("work", "works at A", FactStore.Kind.FACT)!!
        val doubt = s.upsertSlot("work", "works at B", FactStore.Kind.FACT)!!
        assertEquals(FactStore.Status.CONTRADICTED, doubt.status)
        assertTrue(s.confirm(doubt.id))
        assertEquals("works at B", s.get(f.id)!!.text)
        assertEquals(FactStore.Status.SUPERSEDED, s.get(doubt.id)!!.status)
    }
}
