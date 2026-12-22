package org.ecangi.agent.iaaa.learning

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.cognitive.Lessons
import org.ecangi.agent.iaaa.governance.ApprovalPolicy
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate

/** The whole supervised cycle on the real stores: evidence, suggestion, his decision, the rule in use, withdrawal. */
class LearningReviewTest {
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

    @Test fun aSuggestionChangesNothingUntilHeApprovesItThenItIsUsed() = runBlocking {
        days("read_web_page", Outcome.FAILED, 4, today.minusDays(2), 3)
        assertEquals(listOf("weak:read_web_page"), review().view().suggestions.map { it.id })
        assertEquals("nothing is in the model's context before his approval", "", note())
        assertTrue(review().approve("weak:read_web_page"))
        assertTrue(note(), note().contains("read_web_page often fails on this phone"))
        val view = review().view()
        assertTrue(view.suggestions.isEmpty())
        assertEquals(Lessons.Kind.EXPERIENCE, view.rules.single().kind)
        assertEquals("weak:read_web_page", view.rules.single().origin)
        assertFalse("a second tap on a stale card does nothing", review().approve("weak:read_web_page"))
        assertEquals(1, memory().recallAll().size)
    }

    @Test fun aRuleIsWithdrawnWhenLaterExperienceContradictsItAndOnlyWithHisApproval() = runBlocking {
        days("read_web_page", Outcome.FAILED, 4, today.minusDays(2), 3)
        assertTrue(review().approve("weak:read_web_page"))
        val approvedOn = today
        today = today.plusDays(6)
        days("read_web_page", Outcome.WORKED, 2, approvedOn.plusDays(1), 5)
        assertEquals(listOf("retire:weak:read_web_page"), review().view().suggestions.map { it.id })
        assertTrue("still in force until he decides", note().contains("read_web_page often fails"))
        assertTrue(review().approve("retire:weak:read_web_page"))
        assertEquals("", note())
        assertTrue(review().view().suggestions.isEmpty())
        assertEquals("the withdrawn rule can be restored from the trash", 1, memory().trashed().size)
    }

    @Test fun aRefusedSuggestionStaysAwayUntilHeAsksToSeeItAgain() = runBlocking {
        days("dial", Outcome.DECLINED, 2, today.minusDays(2), 3)
        assertTrue(review().reject("declined:dial"))
        days("dial", Outcome.DECLINED, 5, today.minusDays(1), 2)
        assertTrue(review().view().suggestions.isEmpty())
        assertEquals(1, review().view().refused)
        assertEquals("", note())
        assertEquals(1, store().reopenRejected())
        assertEquals(listOf("declined:dial"), review().view().suggestions.map { it.id })
    }

    @Test fun aRuleHeDropsStaysDroppedEvenIfThePatternContinues() = runBlocking {
        days("dial", Outcome.DECLINED, 2, today.minusDays(2), 3)
        assertTrue(review().approve("declined:dial"))
        assertTrue(review().drop(review().view().rules.single().key))
        days("dial", Outcome.DECLINED, 5, today.minusDays(1), 2)
        assertEquals("", note())
        assertTrue(review().view().suggestions.isEmpty())
    }

    @Test fun anInventedSuggestionIdApprovesNothing() = runBlocking {
        for (id in listOf("weak:payment", "retire:weak:x", "declined:send_email", "grant:all", ""))
            assertFalse(id, review().approve(id) || review().reject(id))
        assertTrue(memory().recallAll().isEmpty())
        assertTrue(store().load().rulings.isEmpty())
    }

    @Test fun aGuessBecomesHisRuleOnlyWhenHeConfirmsIt() = runBlocking {
        withContext(PhoneIntents.Owner("شو الأخبار؟")) {
            Lessons.Tool(memory()).execute(JSONObject().put("lesson", "Prefers short news").put("scope", "standing")
                .put("basis", "inferred").put("kind", "preference"))
        }
        val guess = review().view().guesses.single()
        assertTrue(note().contains("Possible preferences"))
        assertTrue(review().confirm(guess.key))
        assertFalse(note(), note().contains("Possible preferences"))
        assertEquals(listOf("Prefers short news"), review().view().rules.map { it.text })
        assertEquals(Lessons.Kind.PREFERENCE, review().view().rules.single().kind)
        assertFalse(review().confirm(guess.key))
        assertFalse("only lessons can be dropped here", review().drop("his son"))
    }

    @Test fun everyRuleItCanWriteIsAdviceAndTouchesNoApproval() {
        val tools = listOf("send_email", "payment", "dial", "forget", "learn_lesson", "web_search")
        val before = tools.associateWith { ApprovalPolicy.tierOf(it) to ApprovalPolicy.asksFirst(it, true) }
        for (kind in SuggestionKind.entries) for (tool in tools) {
            val made = LearningReview.lesson(Suggestion("i", kind, tool, 1, 1))
            if (kind == SuggestionKind.RETIRE) { assertNull(made); continue }
            val text = requireNotNull(made).first
            assertTrue(text, text.length <= 300)
            assertFalse(text, Regex("without (asking|approval)|automatically|permission").containsMatchIn(text))
            assertNotNull(Lessons.key(text))
        }
        assertEquals(before, tools.associateWith { ApprovalPolicy.tierOf(it) to ApprovalPolicy.asksFirst(it, true) })
    }

    @Test fun governanceNeverReadsLearningAndOnlyHisScreenDecides() {
        val root = File("src/main/java/org/ecangi/agent")
        val files = root.walkTopDown().filter { it.extension == "kt" }.toList()
        files.filter { it.parentFile.name == "governance" || it.name in setOf("RunPolicy.kt", "ActionPolicy.kt",
            "SessionToolApproval.kt", "ScreenPolicy.kt") }.also { assertTrue(it.size > 4) }
            .forEach { assertFalse(it.name, it.readText().contains("iaaa.learning")) }
        val deciders = files.filter { it.readText().contains("LearningReview(") }.map { it.name }.toSet()
        assertEquals(setOf("LearningReview.kt", "LearningScreen.kt"), deciders)
    }
}
