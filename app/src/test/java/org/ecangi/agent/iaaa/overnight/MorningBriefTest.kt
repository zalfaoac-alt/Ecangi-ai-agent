package org.ecangi.agent.iaaa.overnight

import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.cleanv2.speaking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant
import java.time.ZoneOffset

class MorningBriefTest {
    @get:Rule val temp = TemporaryFolder()

    private val source = "123e4567-e89b-12d3-a456-426614174000"
    private val finding = "The fund accepts applications from rural cooperatives until March."
    private val tasks by lazy { BackgroundTaskStore(temp.newFolder("tasks")) }

    private fun millis(text: String) = Instant.parse(text).toEpochMilli()

    private fun completed(title: String): BackgroundTaskStore.Task {
        val task = tasks.create(listOf(title))
        val step = requireNotNull(tasks.begin(task.id, "w"))
        val proof = BackgroundTaskStore.Verified(listOf(BackgroundTaskStore.Citation(finding, finding, source)), 1)
        assertTrue(tasks.complete(task.id, "w", step.id, proof))
        return task
    }

    private fun paused(title: String): BackgroundTaskStore.Task {
        val task = tasks.create(listOf(title, "second step"))
        requireNotNull(tasks.begin(task.id, "w"))
        assertTrue(tasks.pause(task.id, "w", "unverified_claim"))
        return task
    }

    private fun brief(ids: List<String>, spend: Long?, reason: String = OvernightRunner.ALL_DONE,
        language: String = "en") = speaking(language) { MorningBrief.build(
        OvernightStore.Last(ids, reason, millis("2026-12-20T00:00:00Z"), millis("2026-12-20T04:12:00Z"), 3, spend),
        tasks::get, ZoneOffset.UTC,
    ) }

    @Test fun theBriefSaysWhatEachTaskDidWithItsVerifiedFinding() {
        val done = completed("Find grants for rural agro-food businesses")
        val stopped = paused("Compare logistics jobs in development projects")
        val waiting = tasks.create(listOf("Read the tender notice", "Summarise the deadlines"))
        val text = brief(listOf(done.id, stopped.id, waiting.id, "gone"), 40_000L)
        assertTrue(text.contains("12:00 AM to 4:12 AM"))
        assertTrue(text.contains("Estimated DeepSeek cost: $0.04 (estimate from token counts"))
        assertTrue("the scope of the figure is stated", text.contains("all Eagle use of DeepSeek during the night"))
        assertTrue(text.contains("web search and other providers not included"))
        assertFalse("never presented as a bill", text.contains("Cost tonight"))
        assertTrue(text.contains(
            "1. Done: Find grants for rural agro-food businesses. Verified findings with sources: 1."))
        assertTrue(text.contains("Unsupported dropped: 1."))
        assertTrue(text.contains(finding))
        assertTrue(text.contains("2. Stopped: Compare logistics jobs"))
        assertTrue(text.contains("Step 1 of 2 failed. It was not retried."))
        assertTrue(text.contains("3. Not finished: Read the tender notice. 0 of 2 steps done; it goes on next night."))
        assertTrue(text.contains("4. Removed"))
    }

    @Test fun anUnmeteredCostIsUnknownNeverZero() {
        val text = brief(emptyList(), null)
        assertTrue(text.contains("Estimated DeepSeek cost: unknown"))
        assertFalse(text.contains("$0.00"))
    }

    @Test fun everyReasonHasPlainWords() {
        listOf(OvernightRunner.ALL_DONE, OvernightRunner.NOTHING_RUNNABLE, OvernightPolicy.WINDOW_CLOSED,
            OvernightPolicy.BUDGET, OvernightPolicy.STOPPED, OvernightPolicy.MODULE_OFF,
            OvernightPolicy.BATTERY_LOW, OvernightPolicy.BEFORE_WINDOW, OvernightPolicy.PEAK_PRICE)
            .map { code -> MorningBrief.reasonText(code) }.also { assertEquals(it.size, it.toSet().size) }
            .forEach { said -> assertFalse(said, said == MorningBrief.reasonText("some_new_code") || "_" in said) }
        assertFalse("a code is never shown", "some_new_code" in MorningBrief.reasonText("some_new_code"))
        assertTrue(brief(emptyList(), 0L, OvernightPolicy.WINDOW_CLOSED).contains("closed at 7:00 AM"))
    }

    @Test fun theBriefNamesTheMindThatWorked() {
        val last = OvernightStore.Last(emptyList(), OvernightPolicy.BUDGET, 0, 0, 0, 10_000,
            "backup:a.example/m#12345678")
        val text = speaking("en") { MorningBrief.build(last, { null }, java.time.ZoneOffset.UTC) }
        assertTrue(text, text.contains("Estimated a.example/m cost: $0.01 (estimate from token counts at the prices"))
        assertTrue(text, text.contains(
            "No budget is set for a.example/m or it is used up, and no free service was ready."))
        assertFalse(text, text.contains("DeepSeek"))
    }

    /** He reads the brief in the morning in his language: nothing of it is in English when Eagle speaks Arabic. */
    @Test fun theWholeBriefIsInHisLanguage() {
        val done = completed("ابحث عن منح")
        val stopped = paused("قارن الوظائف")
        val text = brief(listOf(done.id, stopped.id, "gone"), 40_000L, OvernightPolicy.BATTERY_LOW, "ar").replace(
            finding, "")
        assertTrue(text, "كانت البطارية منخفضة" in text && "اكتملت: ابحث عن منح" in text && "12:00 AM" in text)
        assertEquals(text, emptyList<String>(), Regex("[A-Za-z]{3,}").findAll(text).map { it.value }
            .filter { it != "DeepSeek" }.toList())
        assertTrue("Raison de l’arrêt" in brief(listOf(done.id), 1L, language = "fr"))
    }
}
