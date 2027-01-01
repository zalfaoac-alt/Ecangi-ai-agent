package org.ecangi.agent.iaaa

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackgroundTaskWorkerTest {
    @get:Rule val temp = TemporaryFolder()
    private fun store() = BackgroundTaskStore(temp.root)
    private val id = "123e4567-e89b-12d3-a456-426614174000"
    private fun proof(text: String) = BackgroundTaskStore.Verified(
        listOf(BackgroundTaskStore.Citation(text, text, id)), 0)
    private fun claim(text: String, quote: String? = text, sourceId: String? = id) =
        JSONObject().put("text", text)
            .put("quote", quote ?: JSONObject.NULL).put("sourceId", sourceId ?: JSONObject.NULL)

    @Test fun workerAdvancesOneCheckpointAtATime() = runBlocking {
        val task = store().create(listOf("one", "two", "three"))
        val seen = mutableListOf<String>()
        for (i in 1..3) {
            val outcome = BackgroundTaskWorker.advanceOne(store(), task.id, "w$i", execute = {
                seen.add(it)
                proof("verified $it")
            })
            assertEquals(if (i == 3) BackgroundTaskWorker.Companion.Outcome.FINISHED
                else BackgroundTaskWorker.Companion.Outcome.CHECKPOINTED, outcome)
        }
        assertEquals(listOf("one", "two", "three"), seen)
        assertNull(store().begin(task.id, "w4"))
    }

    @Test fun restartedOldWorkRequestCannotExecuteNextCheckpoint() = runBlocking {
        val task = store().create(listOf("one", "two"))
        val expected = task.steps[0].id
        val first = BackgroundTaskWorker.advanceOne(store(), task.id, "w1",
            expectedStepId = expected) { proof("first verified") }
        assertEquals(BackgroundTaskWorker.Companion.Outcome.CHECKPOINTED, first)
        var executed = false
        val replay = BackgroundTaskWorker.advanceOne(store(), task.id, "w1-restarted",
            expectedStepId = expected) {
            executed = true
            proof("would violate once-per-step")
        }
        assertEquals(BackgroundTaskWorker.Companion.Outcome.SKIPPED, replay)
        assertFalse(executed)
        assertEquals(1, store().get(task.id)!!.next)
        assertEquals("first verified", store().get(task.id)!!.steps.first().answer)
    }

    @Test fun cancellationDuringExecutionDoesNotCommitOrAdvance() = runBlocking {
        val task = store().create(listOf("one", "two", "three"))
        BackgroundTaskWorker.advanceOne(store(), task.id, "w1") { proof("first result") }
        val result = BackgroundTaskWorker.advanceOne(store(), task.id, "w2") {
            assertEquals("two", it)
            store().cancel(task.id)
            proof("late result")
        }
        assertEquals(BackgroundTaskWorker.Companion.Outcome.SKIPPED, result)
        assertEquals(1, store().get(task.id)!!.next)
        assertEquals(BackgroundTaskStore.State.CANCELLED, store().get(task.id)!!.state)
    }

    /** The owner's Stop holds for a task he started in the background too: nothing is asked while it is on. */
    @Test fun nothingIsAskedWhileTheOwnersStopIsOnAndTheTaskEndsForGood() = runBlocking {
        val task = store().create(listOf("one", "two"))
        var asked = 0
        ScreenPolicy.stopAll(byOwner = true)
        try {
            BackgroundTaskWorker.advanceOne(store(), task.id, "w1") { asked++; proof("never") }
        } finally { ScreenPolicy.resume(byOwner = true) }
        assertEquals("a model was asked although Eagle was stopped", 0, asked)
        // His decision of 31 Dec 2026: Stop is final. Only a new request of his starts work again.
        assertEquals(BackgroundTaskStore.State.CANCELLED, store().get(task.id)!!.state)
        assertFalse(store().resume(task.id))
        assertEquals(BackgroundTaskWorker.Companion.Outcome.SKIPPED,
            BackgroundTaskWorker.advanceOne(store(), task.id, "w2") { proof("never") })
    }

    @Test fun theOwnersStopEndsTheCallInFlightAndKeepsTheEarlierSteps() = runBlocking {
        val task = store().create(listOf("one", "two"))
        BackgroundTaskWorker.advanceOne(store(), task.id, "w1") { proof("first") }
        var returned = false
        try {
            withTimeout(5_000) {
                BackgroundTaskWorker.advanceOne(store(), task.id, "w2") {
                    ScreenPolicy.stopAll(byOwner = true)
                    delay(60_000)
                    returned = true
                    proof("late")
                }
            }
        } finally { ScreenPolicy.resume(byOwner = true) }
        val left = store().get(task.id)!!
        assertFalse(returned)
        assertEquals(BackgroundTaskStore.State.CANCELLED, left.state)
        assertEquals("first", left.steps.first().answer)
        assertEquals(1, left.next)
    }

    @Test fun syntheticSelfVerificationClaimIsNotAcceptedAsFact() {
        val self = "تحققتُ فعلياً من الصفحة والمعلومات المذكورة."
        assertTrue(BackgroundTaskWorker.selfVerificationClaim(self))
        assertTrue(BackgroundTaskWorker.selfVerificationClaim("راجعت المصدر بنفسي"))
        assertFalse(BackgroundTaskWorker.selfVerificationClaim("المحصول ارتفع سنة 2025"))
        val raw = JSONArray().put(claim(self, null, null)).toString()
        try { BackgroundTaskWorker.verifiedFinal(raw, mapOf(id to "example")); fail("Must not store") }
        catch (e: BackgroundTaskWorker.Companion.VerificationFailure) {
            assertEquals("unverified_claim", e.code)
        }
    }

    @Test fun validSourceQuotationIsAcceptedByExistingPhaseThreeChecker() {
        val quote = "تزداد أهمية الزراعة المستدامة في المجتمعات الريفية."
        val result = BackgroundTaskWorker.verifiedFinal(
            JSONArray().put(claim(quote)).toString(), mapOf(id to quote))
        assertEquals(quote, result.citations.single().text)
        assertEquals(quote, result.citations.single().quote)
        assertEquals(id, result.citations.single().sourceId)
    }


    @Test fun typedFactWithFourExactKeysIsSupportedWithoutDiscard() {
        val quote = "تزداد أهمية الزراعة المستدامة في المجتمعات الريفية."
        val typed = claim(quote).put("type", "fact")
        val result = BackgroundTaskWorker.verifiedFinal(
            JSONArray().put(typed).toString(), mapOf(id to quote))
        assertEquals(1, result.citations.size)
        assertEquals(0, result.discarded)
        assertEquals(quote, result.citations.single().quote)
        assertEquals(id, result.citations.single().sourceId)
    }

    @Test fun legacyAndTypedFactsBothProduceCitationsWithoutDiscard() {
        val quote = "تزداد أهمية الزراعة المستدامة في المجتمعات الريفية."
        val raw = JSONArray().put(claim(quote)).put(claim(quote).put("type", "fact"))
        val result = BackgroundTaskWorker.verifiedFinal(raw.toString(), mapOf(id to quote))
        assertEquals(2, result.citations.size)
        assertEquals(0, result.discarded)
        assertTrue(result.citations.all { it.quote == quote && it.sourceId == id })
    }

    @Test fun typedFactAndAnalysisKeepOnlyFactAndCountDiscard() {
        val quote = "تزداد أهمية الزراعة المستدامة في المجتمعات الريفية."
        val analysis = claim(quote).put("type", "analysis")
        val raw = JSONArray().put(claim(quote).put("type", "fact")).put(analysis)
        val result = BackgroundTaskWorker.verifiedFinal(raw.toString(), mapOf(id to quote))
        assertEquals(1, result.citations.size)
        assertEquals(1, result.discarded)
        assertEquals(quote, result.citations.single().quote)
    }

    @Test fun calcClaimAloneThrowsVerificationFailure() {
        val quote = "تزداد أهمية الزراعة المستدامة في المجتمعات الريفية."
        val raw = JSONArray().put(claim(quote).put("type", "calc")).toString()
        try {
            BackgroundTaskWorker.verifiedFinal(raw, mapOf(id to quote))
            fail("Calc-only result must be rejected")
        } catch (e: BackgroundTaskWorker.Companion.VerificationFailure) {
            assertEquals("verification_failed", e.code)
        }
    }

    @Test fun typedFactWithFifthExtraKeyThrowsVerificationFailure() {
        val quote = "تزداد أهمية الزراعة المستدامة في المجتمعات الريفية."
        val extra = claim(quote).put("type", "fact").put("unexpected", true)
        val raw = JSONArray().put(extra).toString()
        try {
            BackgroundTaskWorker.verifiedFinal(raw, mapOf(id to quote))
            fail("A typed claim with an extra key must not produce citations")
        } catch (e: BackgroundTaskWorker.Companion.VerificationFailure) {
            assertEquals("verification_failed", e.code)
        }
    }

    @Test fun mixedSupportedAndUnverifiedIsPartiallySaved() {
        val quote = "A synthetic irrigation study measured soil moisture over time."
        val raw = JSONArray().put(claim(quote)).put(claim("Source description is not backed", null, null)).toString()
        val result = BackgroundTaskWorker.verifiedFinal(raw, mapOf(id to quote))
        assertEquals(1, result.citations.size)
        assertEquals(1, result.discarded)
        assertEquals(quote, result.citations.single().text)
        assertFalse(result.citations.any { it.text.contains("Source description") })
    }

    @Test fun unsupportedCitationFromPreviousStepIsRejectedAsUnknownSource() {
        val quote = "The previous investigation reported an experimental outcome."
        val oldSource = "123e4567-e89b-12d3-a456-426614174001"
        val raw = JSONArray().put(claim(quote, quote, oldSource)).toString()
        try { BackgroundTaskWorker.verifiedFinal(raw, mapOf(id to quote)); fail("Old source must fail") }
        catch (e: BackgroundTaskWorker.Companion.VerificationFailure) {
            assertEquals("unknown_source", e.code)
        }
    }

    @Test fun verificationFailureRetainsPreciseReason() {
        try { BackgroundTaskWorker.verifiedFinal("not json", emptyMap()); fail("Must reject") }
        catch (e: BackgroundTaskWorker.Companion.VerificationFailure) {
            assertEquals("verification_failed", e.code)
        }
        val raw = JSONArray().put(claim("Some unsupported conclusion.", null, null)).toString()
        try { BackgroundTaskWorker.verifiedFinal(raw, emptyMap()); fail("Must reject") }
        catch (e: BackgroundTaskWorker.Companion.VerificationFailure) {
            assertEquals("unverified_claim", e.code)
        }
    }

    @Test fun shortQuotationStoresActualFailureCode() {
        val raw = JSONArray().put(claim("Short quote.")).toString()
        try { BackgroundTaskWorker.verifiedFinal(raw, mapOf(id to "Short quote.")); fail("Must reject") }
        catch (e: BackgroundTaskWorker.Companion.VerificationFailure) {
            assertEquals("quote_too_short", e.code)
        }
    }

    @Test fun nextStepReceivesOnlyVerifiedCheckpointAnswersAsContext() {
        val task = store().create(listOf("Read first", "Synthesize next"))
        val first = requireNotNull(store().begin(task.id, "w1"))
        assertTrue(store().complete(task.id, "w1", first.id, proof("Verified synthetic final answer.")))
        val next = BackgroundTaskWorker.promptWithCheckpoints(
            requireNotNull(store().get(task.id)), "Synthesize next")
        assertTrue(next.contains("Verified synthetic final answer."))
        assertTrue(next.contains("Synthesize next"))
        assertTrue(next.contains("reread original pages"))
        assertFalse(next.contains("SYNTHETIC_RAW_PAGE_BODY"))
    }
    @Test fun auditCannotClaimBackgroundWorkWithATagOrRetainedOrigin() = runBlocking {
        val initial = store().create(listOf("fixture"))
        val session = org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary.Session()
        val marked = kotlinx.coroutines.withContext(session) {
            BackgroundTaskWorker.advanceOne(store(), initial.id, "audit") {
                throw AssertionError("Background step ran") }
        }
        val unmarked = BackgroundTaskWorker.advanceOne(store(), initial.id, "audit",
            boundAuditId = session.auditId) { throw AssertionError("Background step ran after context loss") }
        assertEquals(BackgroundTaskWorker.Companion.Outcome.SKIPPED, marked)
        assertEquals(BackgroundTaskWorker.Companion.Outcome.SKIPPED, unmarked)
        assertEquals(initial, store().get(initial.id))
    }
}
