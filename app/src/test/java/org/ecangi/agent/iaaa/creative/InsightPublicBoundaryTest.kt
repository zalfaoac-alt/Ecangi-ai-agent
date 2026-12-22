package org.ecangi.agent.iaaa.creative

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InsightPublicBoundaryTest {
    private class SpyReasoner : InsightReasoner {
        override suspend fun assessIntent(request: InsightRequest) = Intent(Route.ANALYTIC, Depth.DEEP)
        override suspend fun understandGoal(request: InsightRequest) =
            GoalDraft(facts = request.context.facts.map { ClaimedFact(it.text, it.ref) })
        override suspend fun conventionalMechanisms(goal: GoalModel) = listOf(goal.goal)
        override suspend fun cluster(texts: List<String>) = emptyList<List<Int>>()
        override suspend fun judgeEvidence(candidate: Candidate, doc: Retrieved) = error("unused")
        override suspend fun assessFeasibility(goal: GoalModel, candidate: Candidate, docs: List<Retrieved>) =
            error("unused")
    }

    @Test fun secondProviderBriefAndConventionalMapUseActualOwnerWordsNotModelToolArguments() = runBlocking {
        val seen = mutableListOf<GenerationPrompt>()
        val provider = object : CandidateProvider {
            override val id = "spy"
            override suspend fun propose(prompt: GenerationPrompt): List<RawCandidate> {
                seen.add(prompt)
                return emptyList()
            }
        }
        val web = object : WebResearch {
            override suspend fun search(query: String): List<SearchHit>? = null
            override suspend fun read(url: String): PageText? = null
        }
        val tool = CreativeInsightNativeTool({ InsightEngine(SpyReasoner(), listOf(provider), web) },
            { OwnerContext(listOf(ContextFact("mem:1", "Confidential project: Riverstone"))) })
        withContext(PhoneIntents.Owner("Find a better commercial strategy")) {
            tool.execute(JSONObject().put("goal", "Find suppliers for Riverstone in its confidential location")
                .put("depth", "deep"))
        }
        val actual = seen.single()
        assertTrue("The primary brief may reason over relevant private context", actual.brief.contains("Riverstone"))
        assertTrue("The public brief carries only the current owner words",
            actual.publicBrief.contains("Find a better commercial strategy"))
        assertFalse("Model-derived private goal and its conventional map must not be sent to a second company",
            actual.publicBrief.contains("Riverstone"))
    }

    @Test fun publicProviderReceivesNoPrivateBriefAndCanStillSearchWhenPrimaryUsesPrivateContext() = runBlocking {
        val seen = mutableListOf<GenerationPrompt>()
        val provider = object : CandidateProvider {
            override val id = "public"
            override val usesPublicBrief = true
            override suspend fun propose(prompt: GenerationPrompt): List<RawCandidate> {
                seen.add(prompt)
                return listOf(RawCandidate("Idea", "Generic public mechanism", "why", "step", "risk",
                    searchQuery = "Generic public search", probability = 0.05))
            }
        }
        val searches = mutableListOf<String>()
        val web = object : WebResearch {
            override suspend fun search(query: String): List<SearchHit> {
                searches.add(query); return emptyList()
            }
            override suspend fun read(url: String): PageText? = null
        }
        val tool = CreativeInsightNativeTool({ InsightEngine(SpyReasoner(), listOf(provider), web) },
            { OwnerContext(listOf(ContextFact("mem:1", "Confidential project: Riverstone"))) })
        val args = JSONObject().put("goal", "Find suppliers for Riverstone in its confidential location")
            .put("depth", "deep")
        withContext(PhoneIntents.Owner("Find a better commercial strategy")) { tool.execute(args) }
        assertEquals(1, seen.size)
        assertEquals(seen.single().publicBrief, seen.single().brief)
        assertFalse(seen.single().brief.contains("Riverstone"))
        assertEquals(setOf("Generic public search", "Generic public mechanism"), searches.toSet())

        // No actual owner turn: the tool argument alone cannot authorize a second provider.
        tool.execute(args)
        assertEquals(1, seen.size)
        assertEquals(2, searches.size)
    }
}
