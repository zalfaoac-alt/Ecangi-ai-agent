package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.deepmemory.FactStore.Kind.FACT
import org.ecangi.agent.iaaa.deepmemory.FactStore.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FactMergeTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun store(name: String) = FactStore(File(tmp.root, name))

    /** EAG-012: a backup from a phone with a wrong clock would otherwise undo every later word of his. */
    @Test fun aRecordFromTheFutureNeverReplacesAFactOfThisPhone() {
        val now = 1_000_000_000_000L
        val s = store("a")
        val mine = s.add("Lives in Beirut", FACT, now = 10, status = Status.PROVISIONAL)!!
        val forged = FactStore.encode(mine).put("text", "Lives in Rome").put("status", "CONFIRMED").put("updated",
            Long.MAX_VALUE)
        assertEquals(0, s.mergeFrom(org.json.JSONArray().put(forged), now))
        assertEquals(mine, s.get(mine.id))
        assertEquals("a day between two phones is ordinary", 1,
            s.mergeFrom(org.json.JSONArray().put(forged.put("updated", now + 3_600_000)), now))
        assertEquals("Lives in Rome" to Status.CONFIRMED, s.get(mine.id)!!.let { it.text to it.status })
    }

    @Test fun aNewRecordFromTheFutureIsDatedNowSoHisNextWordWins() {
        val now = 1_000_000_000_000L
        val a = store("a"); val b = store("b")
        val id = b.add("Lives in Rome", FACT, now = now * 50)!!.id
        assertEquals(1, a.mergeFrom(b.toJson(), now))
        assertEquals(now to now, a.get(id)!!.let { it.created to it.updated })
        a.update(id, "Lives in Beirut", now = now + 60_000)
        a.mergeFrom(b.toJson(), now + 120_000)
        assertEquals("Lives in Beirut", a.get(id)!!.text)
    }

    /** The other phone's guess is not lost and not believed: it waits for him, once, however often he restores. */
    @Test fun anInferredWordingWaitsBesideHisOwn() {
        val a = store("a"); val b = store("b")
        val id = a.add("Lives in Beirut", FACT, now = 1)!!.id
        b.mergeFrom(a.toJson()); a.confirm(id, now = 2);
            b.update(id, "Lives in Paris", "model", now = 3, byOwner = false)
        repeat(3) { a.mergeFrom(b.toJson()) }
        assertEquals(listOf("Lives in Beirut" to Status.CONFIRMED, "Lives in Paris" to Status.CONTRADICTED),
            a.all().map { it.text to it.status })
        assertEquals(id, a.all().last().contradicts)
        assertEquals(0, a.mergeFrom(b.toJson()))
        assertTrue("his choice settles it", a.confirm(a.all().last().id, now = 9))
        assertEquals("Lives in Paris", a.get(id)!!.text)
    }

    /** The other way round: this phone holds the newer guess, the backup what he confirmed. */
    @Test fun hisConfirmationInTheBackupWinsOverANewerGuessHere() {
        val a = store("a"); val b = store("b")
        val id = a.add("Lives in Beirut", FACT, now = 1)!!.id
        b.mergeFrom(a.toJson()); b.confirm(id, now = 2);
            a.update(id, "Lives in Paris", "model", now = 3, byOwner = false)
        a.mergeFrom(b.toJson())
        assertEquals("Lives in Beirut" to Status.CONFIRMED, a.get(id)!!.let { it.text to it.status })
        assertEquals(2, a.all().size)
    }

    @Test fun hisOwnNewerCorrectionStillWins() {
        val a = store("a"); val b = store("b")
        val id = a.add("Lives in Beirut", FACT, now = 1, status = Status.CONFIRMED)!!.id
        b.mergeFrom(a.toJson()); b.update(id, "Lives in Zahle", "owner", now = 3)
        a.mergeFrom(b.toJson())
        assertEquals("Lives in Zahle", a.get(id)!!.text)
        assertEquals(listOf("Lives in Beirut"), a.get(id)!!.history.map { it.text })
        assertEquals(1, a.all().size)
    }

    @Test fun whatHeDeletedStaysDeleted() {
        val a = store("a"); val b = store("b")
        val id = a.add("Likes tea", FACT, now = 1)!!.id
        a.trash(id, now = 5)
        b.add("Likes tea", FACT, now = 2, status = Status.CONFIRMED, source = "owner")
        assertEquals(0, a.mergeFrom(b.toJson()))
        assertTrue(a.all().isEmpty())
    }

    /** What he confirmed inside one project does not become true for him in general. */
    @Test fun aConfirmationOfOneProjectStaysInIt() {
        val a = store("a"); val b = store("b")
        a.add("The budget is 5000", FACT, now = 1)
        b.add("The budget is 5000", FACT, now = 2, status = Status.CONFIRMED, source = "owner", project = "Home")
        a.mergeFrom(b.toJson())
        assertEquals(setOf("" to Status.PROVISIONAL, "Home" to Status.CONFIRMED),
            a.all().map { it.project to it.status }.toSet())
    }

    @Test fun repeatedWordsInsideOneBackupAreOneFactWithTheStrongerStanding() {
        val a = store("a"); val b = store("b"); val c = store("c")
        b.add("Likes tea", FACT, now = 1); c.add("Likes tea", FACT, now = 2, status = Status.CONFIRMED,
            source = "owner")
        val both = b.toJson().also { all -> c.toJson().let { all.put(it.getJSONObject(0)) } }
        a.mergeFrom(both)
        assertEquals(listOf(Status.CONFIRMED), a.all().map { it.status })
        assertFalse(a.all().single().source == "chat")
    }
}
