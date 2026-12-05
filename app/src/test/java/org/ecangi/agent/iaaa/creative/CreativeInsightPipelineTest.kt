package org.ecangi.agent.iaaa.creative

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CreativeInsightPipelineTest {
    private val f1 = Finding("s1", "A", "https://a.example", "x")
    private val f2 = Finding("s2", "B", "https://b.example", "y")

    private class FakeReasoner(
        var insights: List<Insight> = listOf(Insight("اقترح باقة اشتراك شهرية للزبائن", listOf("s1"), "جرّب باقة")),
        var failSynthesis: Boolean = false,
        var supported: Boolean = true
    ) : InsightReasoner {
        override suspend fun assumptions(goal: String) = listOf("يجب أن يدفع الزبون ثمن كل طلب")
        override suspend fun invert(assumptions: List<String>) = assumptions.map { "لا داعي لأن يدفع الزبون كل مرة" }
        override suspend fun crossDomainQuery(goal: String, localContext: String) = "$goal تجارب من مجالات أخرى"
        override suspend fun synthesize(goal: String, assumptions: List<String>, findings: List<Finding>): List<Insight> {
            if (failSynthesis) error("model down")
            return insights
        }
        override suspend fun supports(claim: String, evidence: List<Finding>) = supported
    }

    @Test fun threeAnglesAreSearched() = runBlocking {
        val queries = mutableListOf<String>()
        CreativeInsightPipeline(FakeReasoner()).run("زيادة المبيعات", "ctx") { q -> queries.add(q); listOf(f1) }
        assertEquals(3, queries.size)
        assertTrue(queries.contains("زيادة المبيعات"))
    }

    @Test fun theLateralQueryCarriesTheGoalAndTheInvertedAssumption() {
        val q = CreativeInsightPipeline.lateralQuery("زيادة المبيعات", listOf("لا داعي لأن يدفع الزبون"))
        assertTrue(q.startsWith("زيادة المبيعات"))
        assertTrue(q.contains("لا داعي"))
    }

    @Test fun theLateralQueryFallsBackToTheGoalWithoutAssumptions() {
        assertEquals("هدف", CreativeInsightPipeline.lateralQuery("هدف", emptyList()))
    }

    @Test fun theLateralQueryIsCappedForTheSearchTool() {
        val long = "x".repeat(400)
        assertTrue(CreativeInsightPipeline.lateralQuery("goal", listOf(long)).length <= CreativeInsightPipeline.MAX_QUERY)
    }

    @Test fun searchesRunAtOnce() = runBlocking {
        val start = System.nanoTime()
        CreativeInsightPipeline(FakeReasoner(), timeoutMs = 2_000L).run("goal", "ctx") { _ -> delay(300); listOf(f1) }
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("took $ms ms, expected about 300 ms, not three in a row", ms < 800)
    }

    @Test fun noFindingsGivesAnHonestFallback() = runBlocking {
        val r = CreativeInsightPipeline(FakeReasoner()).run("goal", "ctx") { null }
        assertTrue(r is PipelineResult.Fallback)
        assertTrue((r as PipelineResult.Fallback).message.contains("تعذّر"))
    }

    @Test fun aSlowSearchTimesOutAndTheRunContinues() = runBlocking {
        val r = CreativeInsightPipeline(FakeReasoner(insights = listOf(Insight("اقترح باقة اشتراك شهرية", listOf("s2"), "افعل"))), 50L)
            .run("goal", "ctx") { q -> if (q == "goal") { delay(500); listOf(f1) } else listOf(f2) }
        assertTrue(r is PipelineResult.Insights)
    }

    @Test fun anUngroundedInsightIsDropped() {
        val proposed = listOf(
            Insight("جيد جدًا فكرة", listOf("s1"), "افعل"),
            Insight("مختلق كليًا هنا", listOf("s99"), "افعل"),
            Insight("بلا فعل أبدًا", listOf("s1"), " "),
            Insight("بلا مصدر أبدًا", emptyList(), "افعل")
        )
        val out = CreativeInsightPipeline.filterGroundedAndActionable(proposed, listOf(f1))
        assertEquals(listOf("جيد جدًا فكرة"), out.map { it.claim })
    }

    @Test fun duplicateClaimsAreKeptOnce() {
        val out = CreativeInsightPipeline.filterGroundedAndActionable(
            listOf(Insight("Same Idea Here", listOf("s1"), "x"), Insight(" same idea here ", listOf("s1"), "y")), listOf(f1))
        assertEquals(1, out.size)
    }

    @Test fun aClaimThatRestatesTheGoalIsDropped() {
        val out = CreativeInsightPipeline.filterNovel(
            listOf(Insight("زيادة المبيعات!", listOf("s1"), "x"), Insight("باقة اشتراك شهرية للزبائن", listOf("s1"), "x")),
            "زيادة المبيعات", listOf("يجب أن يدفع الزبون ثمن كل طلب"))
        assertEquals(listOf("باقة اشتراك شهرية للزبائن"), out.map { it.claim })
    }

    @Test fun aClaimThatRestatesAnAssumptionIsDropped() {
        val out = CreativeInsightPipeline.filterNovel(
            listOf(Insight("يجب أن يدفع الزبون ثمن كل طلب", listOf("s1"), "x")),
            "زيادة المبيعات", listOf("يجب أن يدفع الزبون ثمن كل طلب"))
        assertTrue(out.isEmpty())
    }

    @Test fun anUnsupportedClaimIsDroppedEvenWithAValidCitation() = runBlocking {
        val r = CreativeInsightPipeline(FakeReasoner(supported = false)).run("زيادة المبيعات", "ctx") { listOf(f1) }
        assertTrue(r is PipelineResult.Fallback)
    }

    @Test fun aFailedSupportCheckCountsAsUnsupported() = runBlocking {
        val reasoner = object : InsightReasoner by FakeReasoner() {
            override suspend fun supports(claim: String, evidence: List<Finding>): Boolean = error("down")
        }
        val r = CreativeInsightPipeline(reasoner).run("زيادة المبيعات", "ctx") { listOf(f1) }
        assertTrue(r is PipelineResult.Fallback)
    }

    @Test fun aFailedSynthesisFallsBackInsteadOfCrashing() = runBlocking {
        val r = CreativeInsightPipeline(FakeReasoner(failSynthesis = true)).run("زيادة المبيعات", "ctx") { listOf(f1) }
        assertTrue(r is PipelineResult.Fallback)
    }

    @Test fun aSupportedInsightIsReturnedWithItsSources() = runBlocking {
        val r = CreativeInsightPipeline(FakeReasoner()).run("زيادة المبيعات", "ctx") { listOf(f1) }
        assertEquals(listOf("s1"), (r as PipelineResult.Insights).items.single().sourceIds)
        assertFalse(r.items.isEmpty())
    }
}
