package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.deepmemory.ThreadLedger.Kind
import org.ecangi.agent.iaaa.deepmemory.ThreadLedger.Note
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ThreadLedgerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val file get() = File(tmp.root, "topics.json")
    private val ledger get() = ThreadLedger(file)

    private fun start() = ledger.keep(Note(null, "شقة طرابلس", listOf(Kind.GOAL to "شراء شقة",
        Kind.OPEN to "كم سعر المتر؟")), "", "c1", 100, 200)!!

    @Test fun aCardGrowsAndEveryLineSaysWhereItCameFrom() {
        val card = start()
        val open = card.lines.single { it.kind == Kind.OPEN }
        val goal = card.lines.single { it.kind == Kind.GOAL }
        ledger.keep(Note(card.id, "", listOf(Kind.DECISION to "الميزانية 90 ألف", Kind.GOAL to "شراء شقة"),
            mapOf(goal.id to "شراء شقة بغرفتين"), setOf(open.id)), "", "c2", 300, 400)
        val now = ledger.all().single()
        assertEquals("شراء شقة بغرفتين", now.lines.first { it.id == goal.id }.text)
        assertEquals(listOf("شراء شقة"), now.lines.first { it.id == goal.id }.was)
        assertTrue(now.lines.first { it.id == open.id }.done)
        val decision = now.lines.single { it.kind == Kind.DECISION }
        assertEquals("c2" to 300L, decision.chat to decision.message)
        assertEquals(mapOf("c1" to 200L, "c2" to 400L), now.chats)
    }

    @Test fun whatHeWroteIsNeverChangedByTheMind() {
        val card = start()
        val goal = card.lines.first { it.kind == Kind.GOAL }
        assertTrue(ledger.write(card.id, goal.id, Kind.GOAL, "استئجار شقة"))
        ledger.keep(Note(card.id, "", change = mapOf(goal.id to "شراء فيلا"), settle = setOf(goal.id)), "", "c1", 1)
        val now = ledger.all().single().lines.first { it.id == goal.id }
        assertEquals("استئجار شقة", now.text); assertFalse(now.done); assertTrue(now.his)
    }

    @Test fun projectsDoNotMixAndASecretIsNeverWritten() {
        val card = start()
        assertNull("a card of another project is not continued",
            ledger.keep(Note(card.id, "", listOf(Kind.OPEN to "x y")), "عمل", "c9", 1))
        ledger.keep(Note(null, "دخول", listOf(Kind.SETTLED to "كلمة السر: Abc12345")), "عمل", "c9", 1)
        assertEquals(listOf("شقة طرابلس"), ledger.visible("").map { it.title })
        assertFalse(ThreadLedger.encode(ledger.all()).toString().contains("Abc12345"))
    }

    @Test fun deletingAChatTakesItsLinesAndKeepsWhatHeWrote() {
        val card = start()
        ledger.write(card.id, null, Kind.DECISION, "قراري")
        ledger.keep(Note(null, "سفر", listOf(Kind.GOAL to "رحلة")), "", "c1", 1)
        ledger.forget("c1")
        assertEquals(listOf("قراري"), ledger.all().single().lines.map { it.text })
        ledger.sweep(emptySet())
        assertEquals(1, ledger.all().size)
    }

    @Test fun heClosesDropsRenamesAndDeletes() {
        val card = start(); val open = card.lines.first { it.kind == Kind.OPEN }
        assertTrue(ledger.settle(card.id, open.id, true)); assertTrue(ledger.all().single().lines.first {
            it.id == open.id }.done)
        assertTrue(ledger.drop(card.id, open.id)); assertEquals(1, ledger.all().single().lines.size)
        assertTrue(ledger.rename(card.id, "بيت")); assertFalse(ledger.rename(card.id, " "))
        assertFalse(ledger.write(card.id, null, Kind.OPEN, "  "))
        assertTrue(ledger.delete(card.id)); assertFalse(ledger.delete(card.id)); assertTrue(ledger.all().isEmpty())
    }

    @Test fun aRestoreOnlyAddsAndADamagedFileIsNotReadAsEmpty() {
        val card = start()
        val copy = ThreadLedger.decode(ThreadLedger.encode(ledger.all()))
        val first = card.lines.first()
        ledger.write(card.id, first.id, first.kind, "أحدث"); ledger.drop(card.id, card.lines.last().id)
        assertEquals("what he deleted stays deleted", 0, ledger.mergeFrom(copy))
        assertEquals("أحدث", ledger.all().single().lines.first { it.id == first.id }.text)
        val lost = ThreadLedger(File(tmp.root, "lost.json"))
        assertEquals("what was lost without his word comes back, once", listOf(2, 0), List(2) { lost.mergeFrom(copy) })
        assertEquals(card.lines.map { it.text }, lost.all().single().lines.map { it.text })
        assertThrows(Exception::class.java) { ThreadLedger.decode(org.json.JSONArray("""[{"id":"a","title":"t","lines":[{"id":"l","kind":"NOPE","text":"x"}]}]""")) }
        assertThrows(Exception::class.java) { ThreadLedger.decode(org.json.JSONArray("""[{"id":"","title":"t","lines":[]}]""")) }
    }

    @Test fun aLineThatIsNoLongerThereIsNotCalledSaved() {
        val card = start()
        val line = card.lines.first().id
        assertTrue(ledger.drop(card.id, line))
        val before = file.readBytes()
        assertFalse(ledger.write(card.id, line, Kind.GOAL, "نص جديد"))
        assertFalse(ledger.settle(card.id, line, true))
        assertFalse(ledger.drop(card.id, line))
        assertArrayEquals("nothing was written", before, file.readBytes())
    }

    @Test fun anOlderCopyDoesNotBringBackWhatHeDeleted() {
        val card = start()
        val other = ledger.keep(Note(null, "سفر", listOf(Kind.GOAL to "رحلة إلى روما")), "", "c1", 1)!!
        val copy = ThreadLedger.decode(ThreadLedger.encode(ledger.all()))
        ledger.drop(card.id, card.lines.first().id)
        assertTrue(ledger.delete(other.id))
        assertEquals(0, ledger.mergeFrom(copy))
        assertEquals(1, ledger.all().single().lines.size)
        assertFalse("the words themselves are gone", ThreadLedger.encode(copy.take(0)).toString().contains("روما"))
        assertFalse(ledger.delete(other.id))
        assertEquals("a new phone takes the whole copy", 3, ThreadLedger(File(tmp.root, "new.json")).mergeFrom(copy))
    }

    @Test fun theTopicGoesWithAChatHeMovesToAnotherProject() {
        val card = start()
        ledger.follow("c1", "سكن")
        val moved = ledger.visible("سكن").single()
        assertEquals(card.copy(project = "سكن"), moved)
        assertTrue(ledger.visible("").isEmpty())
    }

    @Test fun ofASharedTopicOnlyTheWordsOfTheMovedChatGo() {
        val card = start()
        ledger.keep(Note(card.id, "", listOf(Kind.DECISION to "الميزانية 90 ألف")), "", "c2", 300, 400)
        ledger.write(card.id, null, Kind.DECISION, "قراري")
        ledger.follow("c2", "سكن", 500)
        assertEquals(listOf("الميزانية 90 ألف"), ledger.visible("سكن").single().lines.map { it.text })
        assertEquals(setOf("شراء شقة", "كم سعر المتر؟", "قراري"), ledger.visible("").single().lines.map { it.text }
            .toSet())
        ledger.follow("c2", "سكن", 600)
        assertEquals("once", 2, ledger.all().size)
    }

    /** Dot M32, M33. */
    @Test fun anAddedLineMovesTheDateAndTheSameWordsAreWrittenOnce() {
        val card = start()
        Thread.sleep(3)
        val after = ledger.keep(Note(card.id, "", listOf(Kind.GOAL to "  شراء   شقة ",
            Kind.DECISION to "الميزانية 90 ألف")), "", "c1", 300, 400)!!
        assertEquals(3, after.lines.size)
        assertTrue(after.updated > card.updated)
    }

    /** Dot D7-08: a line that came back from a copy still goes with its chat. */
    @Test fun whatCameBackFromACopyStillBelongsToItsChat() {
        val card = ledger.keep(Note(null, "سفر", listOf(Kind.GOAL to "رحلة إلى روما")), "", "c1", 1)!!
        val before = ThreadLedger.decode(ThreadLedger.encode(ledger.all()))
        ledger.keep(Note(card.id, "", listOf(Kind.OPEN to "الفندق")), "", "c2", 2)
        val copy = ThreadLedger.decode(ThreadLedger.encode(ledger.all()))
        val phone = ThreadLedger(File(tmp.root, "phone.json"))
        phone.mergeFrom(before)
        assertEquals(1, phone.mergeFrom(copy))
        phone.follow("c2", "سكن")
        assertEquals(listOf("الفندق"), phone.visible("سكن").single().lines.map { it.text })
        phone.forget("c1")
        assertTrue(phone.visible("").isEmpty())
    }
}
