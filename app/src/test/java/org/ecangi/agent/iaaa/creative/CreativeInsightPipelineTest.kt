package org.ecangi.agent.iaaa.creative

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CreativeInsightPipelineTest {
    private val f1 = Finding("s1", "A", "https://a.example", "x")
    private val f2 = Finding("s2", "B", "https://b.example", "y")

    private class FakeReasoner(
        var insights: List<Insight> = emptyList(),
        var failSynthesis: Boolean = false
    ) : InsightReasoner {
        override suspend fun assumptions(goal: String) = listOf("يجب أن يكون الحل شخصيًا")
        override suspend fun invert(assumptions: List<String>) = assumptions.map { "لا داعي لأن يكون $it" }
        override suspend fun crossDomainQuery(goal: String, localContext: String) = "$goal تجارب من مجالات أخرى"
        override suspend fun synthesize(goal: String, assumptions: List<String>, findings: List<Finding>): List<Insight> {
            if (failSynthesis) error("model down")
            return insights
        }
    }

    @Test fun threeAnglesAreSearchedInOrder() = runBlocking {
        val queries = mutableListOf<String>()
        CreativeInsightPipeline(FakeReasoner()).run("goal", "ctx") { q -> queries.add(q); listOf(f1) }
        assertEquals(3, queries.size)
        assertEquals("goal", queries[0])
        assertTrue(queries[1].contains("لا داعي"))
    }

    @Test fun noFindingsGivesAnHonestFallback() = runBlocking {
        val r = CreativeInsightPipeline(FakeReasoner()).run("goal", "ctx") { null }
        assertTrue(r is PipelineResult.Fallback)
        assertTrue((r as PipelineResult.Fallback).message.contains("تعذّر"))
    }

    @Test fun aSlowSearchTimesOutAndTheRunContinues() = runBlocking {
        val r = CreativeInsightPipeline(
            FakeReasoner(insights = listOf(Insight("c", listOf("s2"), "افعل"))), 50L)
            .run("goal", "ctx") { q -> if (q == "goal") { delay(500); listOf(f1) } else listOf(f2) }
        assertTrue(r is PipelineResult.Insights)
    }

    @Test fun anUngroundedInsightIsDropped() = runBlocking {
        val proposed = listOf(
            Insight("جيد", listOf("s1"), "افعل"),
            Insight("مختلق", listOf("s99"), "افعل"),
            Insight("بلا فعل", listOf("s1"), " "),
            Insight("بلا مصدر", emptyList(), "افعل")
        )
        val out = CreativeInsightPipeline.filterGroundedAndActionable(proposed, listOf(f1))
        assertEquals(listOf("جيد"), out.map { it.claim })
    }

    @Test fun duplicateClaimsAreKeptOnce() {
        val out = CreativeInsightPipeline.filterGroundedAndActionable(
            listOf(Insight("A", listOf("s1"), "x"), Insight(" a ", listOf("s1"), "y")), listOf(f1))
        assertEquals(1, out.size)
    }

    @Test fun aFailedSynthesisFallsBackInsteadOfCrashing() = runBlocking {
        val r = CreativeInsightPipeline(FakeReasoner(failSynthesis = true)).run("goal", "ctx") { listOf(f1) }
        assertTrue(r is PipelineResult.Fallback)
    }
}
