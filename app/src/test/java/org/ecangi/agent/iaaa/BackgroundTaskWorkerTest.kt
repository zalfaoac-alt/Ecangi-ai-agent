package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackgroundTaskWorkerTest {
    @get:Rule val temp = TemporaryFolder()
    private fun store() = BackgroundTaskStore(temp.root)

    @Test fun workerAdvancesOneCheckpointAtATime() = runBlocking {
        val task = store().create(listOf("one", "two", "three"))
        val seen = mutableListOf<String>()
        for (i in 1..3) {
            val outcome = BackgroundTaskWorker.advanceOne(store(), task.id, "w$i") {
                seen.add(it)
                "verified $it"
            }
            assertEquals(if (i == 3) BackgroundTaskWorker.Companion.Outcome.FINISHED
                else BackgroundTaskWorker.Companion.Outcome.CHECKPOINTED, outcome)
        }
        assertEquals(listOf("one", "two", "three"), seen)
        assertNull(store().begin(task.id, "w4"))
    }

    @Test fun cancellationDuringExecutionDoesNotCommitOrAdvance() = runBlocking {
        val task = store().create(listOf("one", "two", "three"))
        BackgroundTaskWorker.advanceOne(store(), task.id, "w1") { "first result" }
        val result = BackgroundTaskWorker.advanceOne(store(), task.id, "w2") {
            assertEquals("two", it)
            store().cancel(task.id)
            "late result"
        }
        assertEquals(BackgroundTaskWorker.Companion.Outcome.SKIPPED, result)
        assertEquals(1, store().get(task.id)!!.next)
        assertEquals(BackgroundTaskStore.State.CANCELLED, store().get(task.id)!!.state)
    }

    @Test fun syntheticSelfVerificationClaimIsNotAcceptedAsFact() {
        val self = "تحققتُ فعلياً من الصفحة والمعلومات المذكورة."
        assertTrue(BackgroundTaskWorker.selfVerificationClaim(self))
        assertTrue(BackgroundTaskWorker.selfVerificationClaim("راجعت المصدر بنفسي"))
        assertFalse(BackgroundTaskWorker.selfVerificationClaim("المحصول ارتفع سنة 2025"))
        val id = "123e4567-e89b-12d3-a456-426614174000"
        val page = "تزداد أهمية الزراعة المستدامة في المجتمعات الريفية."
        val raw = JSONArray().put(JSONObject().put("text", self)
            .put("quote", JSONObject.NULL).put("sourceId", JSONObject.NULL)).toString()
        try {
            BackgroundTaskWorker.verifiedFinal(raw, mapOf(id to page))
            fail("Self-verification must not be displayed as verified")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun validSourceQuotationIsAcceptedByExistingPhaseThreeChecker() {
        val id = "123e4567-e89b-12d3-a456-426614174000"
        val quote = "تزداد أهمية الزراعة المستدامة في المجتمعات الريفية."
        val json = JSONArray().put(JSONObject().put("text", quote)
            .put("quote", quote).put("sourceId", id)).toString()
        assertEquals(quote, BackgroundTaskWorker.verifiedFinal(json, mapOf(id to quote)))
    }

    @Test fun nextStepReceivesOnlyVerifiedCheckpointAnswersAsContext() {
        val task = store().create(listOf("Read first", "Synthesize next"))
        val first = requireNotNull(store().begin(task.id, "w1"))
        assertTrue(store().complete(task.id, "w1", first.id, "Verified final answer."))
        val next = BackgroundTaskWorker.promptWithCheckpoints(
            requireNotNull(store().get(task.id)), "Synthesize next")
        assertTrue(next.contains("Verified final answer."))
        assertTrue(next.contains("Synthesize next"))
        assertTrue(next.contains("Reread original sources"))
        assertFalse(next.contains("SYNTHETIC_RAW_PAGE_BODY"))
    }
}
