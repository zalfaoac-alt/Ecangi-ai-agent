package org.ecangi.agent.iaaa.creative

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

class InsightVerifyTest {
    private val page = "A long enough passage about the mechanism that is described here in detail."
    private val reasoner = object : InsightReasoner {
        override suspend fun assessIntent(request: InsightRequest) = Intent(Route.ANALYTIC)
        override suspend fun understandGoal(request: InsightRequest) = GoalDraft()
        override suspend fun conventionalMechanisms(goal: GoalModel) = listOf("the usual way")
        override suspend fun cluster(texts: List<String>) = emptyList<List<Int>>()
        override suspend fun judgeEvidence(candidate: Candidate, doc: Retrieved) =
            EvidenceVerdict(true, true, Stance.SUPPORTS, "passage about the mechanism", sourceHasDirectives = true)
        override suspend fun assessFeasibility(goal: GoalModel, candidate: Candidate, docs: List<Retrieved>) =
            FeasibilityDraft(emptyList(), PreMortem("", "", ""))
    }
    private val provider = object : CandidateProvider {
        override val id = "p1"
        override suspend fun propose(prompt: GenerationPrompt) =
            listOf(RawCandidate("Idea", "A different mechanism. More.", "why", "step", "risk", "other", "idea query", 0.05))
    }
    private val web = object : WebResearch {
        override suspend fun search(query: String) = listOf(SearchHit("https://a.example/$query".replace(" ", "-"), "t", "s"), SearchHit("https://b.example/$query".replace(" ", "-"), "t", "s"))
        override suspend fun read(url: String) = PageText(url, "t", page, 1L)
    }

    @Test fun aSourceThatGivesOrdersToTheAssistantIsExcludedAndHasNoEffect() = runBlocking {
        val o = InsightEngine(reasoner, listOf(provider), web).run(InsightRequest("find something new", "en"))
        assertTrue(o.limits.any { it.contains("instructions") })
        assertTrue(o.rejected.none { it.reason == "COMMON" || it.reason == "ESTABLISHED" })
        assertTrue(o.items.isEmpty())
    }
}
