package org.ecangi.agent.iaaa.learning

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.cognitive.Lessons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate

/** The app is killed at every point between two writes; his order must end the same as if it had not been. */
class LearningOrdersTest {
    @get:Rule val tmp = TemporaryFolder()
    private var today = LocalDate.of(2026, 12, 22)
    private fun store() = ExperienceStore(File(tmp.root, ExperienceStore.FILE_NAME))
    private fun memory() = SovereignMemory(MemoryStore(File(tmp.root, "m.json")), MemoryStore(File(tmp.root, "t.json")))
    /** New objects over the same files every time, as after closing and opening the app. */
    private fun review() = LearningReview(store(), memory()) { today }
    private fun days(tool: String, outcome: Outcome, perDay: Int, from: LocalDate, n: Int) = repeat(n) { d ->
        repeat(perDay) { store().record(from.plusDays(d.toLong()), DayPart.NIGHT, mapOf(tool to outcome)) }
    }
    private fun note() = runBlocking { Lessons.note(memory().recallAll()) }

    private class AppKilled : RuntimeException()

    /** Runs [order] and kills the app at its [cut]-th pause between two writes; true when there was such a pause. */
    private suspend fun killed(cut: Int, order: suspend (LearningReview) -> Unit): Boolean {
        var pause = 0
        val dying = LearningReview(store(), memory(), { if (++pause == cut) throw AppKilled() }) { today }
        return runCatching { order(dying) }.exceptionOrNull() is AppKilled
    }

    /** Audit AL-01: whichever write the app dies after, his approval ends as one rule and one ruling. */
    @Test fun anInterruptedApprovalIsFinishedNotLostOrDoubled() = runBlocking {
        for (cut in 1..2) {
            tmp.root.listFiles().orEmpty().forEach { it.delete() }
            days("dial", Outcome.DECLINED, 2, today.minusDays(2), 3)
            assertTrue("pause $cut", killed(cut) { it.approve("declined:dial") })
            val view = review().view()
            assertTrue("no card he could refuse while the rule is in force", view.suggestions.isEmpty())
            assertEquals("declined:dial", view.rules.single().origin)
            assertEquals(Ruling.APPROVED, store().load().rulings.getValue("declined:dial").ruling)
            assertEquals(view, review().view())
            assertTrue(note().contains("He often declines dial"))
        }
        assertFalse("there is no third pause", killed(3) { it.approve("declined:dial") })
    }

    /** Re-audit: the app dies during his approval, and dies again while finishing it on the next start. */
    @Test fun twoInterruptionsInARowStillEndInOneRule() = runBlocking {
        for (first in 1..2) {
            tmp.root.listFiles().orEmpty().forEach { it.delete() }
            days("dial", Outcome.DECLINED, 2, today.minusDays(2), 3)
            assertTrue("approval, pause $first", killed(first) { it.approve("declined:dial") })
            assertTrue("finishing after pause $first", killed(1) { it.view() })
            val view = review().view()
            assertEquals("declined:dial", view.rules.single().origin)
            assertTrue(view.suggestions.isEmpty())
            assertEquals(1, memory().recallAll().size)
            assertEquals(Ruling.APPROVED, store().load().rulings.getValue("declined:dial").ruling)
        }
    }

    /** Re-audit: the backup is taken between his tap and the rule; the new phone finishes what he ordered. */
    @Test fun anOpenOrderTravelsInTheBackupAndIsFinishedOnTheNewPhone() = runBlocking {
        days("dial", Outcome.DECLINED, 2, today.minusDays(2), 3)
        assertTrue(killed(1) { it.approve("declined:dial") })
        val backup = ExperienceCodec.encode(store().load()).toString()
        assertEquals(Ruling.APPROVING, store().load().rulings.getValue("declined:dial").ruling)
        tmp.root.listFiles().orEmpty().forEach { it.delete() }
        store().mergeFrom(ExperienceCodec.decode(org.json.JSONObject(backup)))
        assertTrue(memory().recallAll().isEmpty())
        assertEquals("declined:dial", review().view().rules.single().origin)
        assertEquals(Ruling.APPROVED, store().load().rulings.getValue("declined:dial").ruling)
        assertTrue(note().contains("He often declines dial"))
    }

    /** Audit AL-02: an interrupted withdrawal ends withdrawn, so new evidence can bring the rule back. */
    @Test fun anInterruptedWithdrawalIsFinished() = runBlocking {
        val first = today
        for (cut in 1..2) {
            tmp.root.listFiles().orEmpty().forEach { it.delete() }
            today = first
            days("x", Outcome.FAILED, 4, today.minusDays(2), 3)
            assertTrue(review().approve("weak:x"))
            today = first.plusDays(6)
            days("x", Outcome.WORKED, 3, first.plusDays(1), 5)
            assertTrue("pause $cut", killed(cut) { it.approve("retire:weak:x") })
            assertTrue(review().view().rules.isEmpty())
            assertEquals(Ruling.RETIRED, store().load().rulings.getValue("weak:x").ruling)
            assertEquals("", note())
            days("x", Outcome.FAILED, 4, today.plusDays(1), 3)
            today = today.plusDays(4)
            // Eleven nights in a row also show a working habit; only the withdrawn rule matters here.
            val back = review().view().suggestions.filter { it.kind == SuggestionKind.WEAK_ROUTE }
            assertEquals(listOf("weak:x"), back.map { it.id })
        }
    }

    @Test fun finishingAnOldOrderNeverRevivesARuleHeDroppedSince() = runBlocking {
        today = LocalDate.now()
        days("dial", Outcome.DECLINED, 2, today.minusDays(2), 3)
        assertTrue(killed(2) { it.approve("declined:dial") })
        val key = memory().recallAll().single().key
        memory().forgetKey(key)   // through the memory screen or the chat, before the learning screen is opened again
        assertTrue(review().view().rules.isEmpty())
        assertEquals("", note())
        assertTrue(review().view().suggestions.isEmpty())
    }
}
