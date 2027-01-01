package org.ecangi.agent.iaaa.creative

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InsightPrivacyRegressionTest {
    private val privateFacts = listOf(
        ContextFact("mem:1", "Confidential project: Riverstone"),
        ContextFact("mem:2", "Private delivery location: near the old bridge"),
        ContextFact("mem:3", "مشروع خاص: الأرز"),
        ContextFact("mem:4", "Projet privé: Cèdre")
    )

    private class Reasoner : InsightReasoner {
        override suspend fun assessIntent(request: InsightRequest) = Intent(Route.ANALYTIC, Depth.DEEP)
        override suspend fun understandGoal(request: InsightRequest) =
            GoalDraft(facts = request.context.facts.map { ClaimedFact(it.text, it.ref) })
        override suspend fun conventionalMechanisms(goal: GoalModel) = emptyList<String>()
        override suspend fun cluster(texts: List<String>) = emptyList<List<Int>>()
        override suspend fun judgeEvidence(candidate: Candidate, doc: Retrieved) = error("No pages in this fixture")
        override suspend fun assessFeasibility(goal: GoalModel, candidate: Candidate, docs: List<Retrieved>) =
            error("No pages in this fixture")
    }

    private fun searches(
        context: OwnerContext, publicGoal: String? = "Find a better commercial strategy"
    ): List<String> = runBlocking {
        val provider = object : CandidateProvider {
            override val id = "primary"
            override suspend fun propose(prompt: GenerationPrompt) = listOf(
                RawCandidate("Idea", "Find buyers beside the historic viaduct", "why", "step", "risk",
                    searchQuery = "Search project Riverstone supplier", probability = 0.05),
                RawCandidate("Idea 2", "Recherche des clients près du pont historique", "why", "step", "risk",
                    searchQuery = "ابحث عن شركات تتعامل مع مشروع الأرز", probability = 0.04)
            )
        }
        val outgoing = mutableListOf<String>()
        val web = object : WebResearch {
            override suspend fun search(query: String): List<SearchHit> {
                outgoing.add(query)
                return emptyList()
            }
            override suspend fun read(url: String): PageText? = null
        }
        val request = InsightRequest("Find a better commercial strategy", context = context, publicGoal = publicGoal)
        InsightEngine(Reasoner(), listOf(provider), web).run(request)
        outgoing
    }

    @Test fun shortPrivateValuesAreDetectedWithoutAKeywordList() {
        assertTrue(Text.leaksOwnerFact("Search project Riverstone supplier", privateFacts))
        assertTrue(Text.leaksOwnerFact("ابحث عن شركات تتعامل مع مشروع الأرز", privateFacts))
        assertTrue(Text.leaksOwnerFact("Chercher un fournisseur pour Cèdre", privateFacts))
        assertFalse(Text.leaksOwnerFact("Search general supplier", privateFacts))
    }

    @Test fun paraphrasesAndTranslationsFromPrivateContextCannotLeaveWithoutConsent() {
        assertEquals(emptyList<String>(), searches(OwnerContext(privateFacts)))
    }

    @Test fun modelDerivedGoalIsPrivateEvenWithoutSelectedLocalFacts() {
        assertEquals(emptyList<String>(), searches(OwnerContext(), "Owner asked a different question"))
        assertEquals(emptyList<String>(), searches(OwnerContext(), null))
    }

    @Test fun publicOnlyGenerationStillRunsQueriesWithoutApproval() {
        assertEquals(EXPECTED_PUBLIC_QUERIES, searches(OwnerContext()).size)
    }

    private companion object {
        const val EXPECTED_PUBLIC_QUERIES = 4
    }
}
