package org.ecangi.agent.iaaa.creative

import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.MemoryStore
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class InsightMemoryScopeTest {
    @get:Rule val dir = TemporaryFolder()
    @Test fun currentOwnerGoalSelectsRelevantMemoryButNotUnrelatedRecentNotes() = kotlinx.coroutines.runBlocking {
        val memory = SovereignMemory(
            MemoryStore(File(dir.root, "scope.json")), MemoryStore(File(dir.root, "scope-trash.json"))
        )
        val related = memory.remember("business", "A small bakery")
        memory.remember("medical appointment", "Unrelated private information")
        val saw = mutableListOf<InsightRequest>()
        val reasoner = object : InsightReasoner {
            override suspend fun assessIntent(request: InsightRequest): Intent {
                saw.add(request); return Intent(Route.DIRECT)
            }
            override suspend fun understandGoal(request: InsightRequest) = error("unused")
            override suspend fun conventionalMechanisms(goal: GoalModel) = error("unused")
            override suspend fun cluster(texts: List<String>) = error("unused")
            override suspend fun judgeEvidence(candidate: Candidate, doc: Retrieved) = error("unused")
            override suspend fun assessFeasibility(goal: GoalModel, candidate: Candidate, docs: List<Retrieved>) =
                error("unused")
        }
        val web = object : WebResearch {
            override suspend fun search(query: String): List<SearchHit>? = null
            override suspend fun read(url: String): PageText? = null
        }
        val t = InsightModule({ memory }, { InsightEngine(reasoner, emptyList(), web) }).tools.first()
        kotlinx.coroutines.withContext(org.ecangi.agent.iaaa.phone.PhoneIntents.Owner("Grow my business")) {
            t.execute(org.json.JSONObject().put("goal", "Grow my business and consult my medical appointment"))
        }
        assertEquals(listOf("mem:${related.id}"), saw.single().context.facts.map { it.ref })
    }
}
