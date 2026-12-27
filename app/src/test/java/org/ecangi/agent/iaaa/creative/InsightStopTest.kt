package org.ecangi.agent.iaaa.creative

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** The owner's central Stop (ScreenPolicy) against a running Insight request, including a Stop that is lifted again at
 * once. */
class InsightStopTest {
    @After fun leaveStopOff() { ScreenPolicy.resume() }

    private val calls = AtomicInteger()
    private val reasoner = object : InsightReasoner {
        override suspend fun assessIntent(request: InsightRequest) = Intent(Route.ANALYTIC).also {
            calls.incrementAndGet() }
        override suspend fun understandGoal(request: InsightRequest) = GoalDraft().also { calls.incrementAndGet() }
        override suspend fun conventionalMechanisms(goal: GoalModel) = listOf("the usual way").also {
            calls.incrementAndGet() }
        override suspend fun cluster(texts: List<String>) = emptyList<List<Int>>().also { calls.incrementAndGet() }
        override suspend fun judgeEvidence(candidate: Candidate, doc: Retrieved) =
            EvidenceVerdict(false, false, Stance.NEUTRAL, "").also { calls.incrementAndGet() }
        override suspend fun assessFeasibility(goal: GoalModel, candidate: Candidate, docs: List<Retrieved>) =
            error("unreachable")
    }
    private val web = object : WebResearch {
        override suspend fun search(query: String): List<SearchHit>? { calls.incrementAndGet(); return emptyList() }
        override suspend fun read(url: String): PageText? { calls.incrementAndGet(); return null }
    }
    private fun engine(provider: CandidateProvider) =
        InsightEngine(reasoner, listOf(provider), web, stop = StopSignal { ScreenPolicy.stopped.get() })

    @Test fun aStopThatIsLiftedAgainImmediatelyStillEndsTheRunningRequestForGood() = runBlocking {
        val inside = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val blocking = object : CandidateProvider {
            override val id = "p1"
            override suspend fun propose(prompt: GenerationPrompt): List<RawCandidate> {
                inside.complete(Unit); release.await()
                calls.incrementAndGet()
                return listOf(RawCandidate("Idea", "Mechanism. More.", "why", "step", "risk", "d", "query", 0.05))
            }
        }
        val request = async { ScreenPolicy.stoppable {
            engine(blocking).run(InsightRequest("find something new", "en")) } }
        withTimeout(10_000) { inside.await() }
        ScreenPolicy.stopAll()
        ScreenPolicy.resume()                       // re-enabled before the request could poll the flag
        assertFalse("the flag is already lifted again", ScreenPolicy.stopped.get())
        val before = calls.get()
        release.complete(Unit)
        try { withTimeout(10_000) { request.await() };
            fail("the stopped request must not complete") } catch (e: CancellationException) {
            if (e is kotlinx.coroutines.TimeoutCancellationException) fail("timed out instead of being stopped") }
        assertEquals("no model, search or page call after the Stop", before, calls.get())
    }

    @Test fun aStopBeforeTheNextCallIsHonouredAndANewRequestAfterReEnablementRunsNormally() = runBlocking {
        val provider = object : CandidateProvider {
            override val id = "p1"
            override suspend fun propose(prompt: GenerationPrompt) = emptyList<RawCandidate>()
        }
        ScreenPolicy.stopAll()
        val stopped = engine(provider).run(InsightRequest("find something new", "en"))
        assertEquals(Status.STOPPED, stopped.status)
        assertEquals(0, calls.get())
        ScreenPolicy.resume()
        val again = engine(provider).run(InsightRequest("find something new", "en"))
        assertTrue(again.status != Status.STOPPED)
        assertTrue(calls.get() > 0)
    }
}
