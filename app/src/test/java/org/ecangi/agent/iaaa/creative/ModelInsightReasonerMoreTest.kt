package org.ecangi.agent.iaaa.creative

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

class ModelInsightReasonerMoreTest {
    private class Reply(val text: String?) : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) =
            ModelTurn(text)
    }

    private val request = InsightRequest("grow", "en", OwnerContext(emptyList()))

    private fun failsWith(block: suspend () -> Unit) {
        try { runBlocking { block() }; fail("expected a failure") } catch (_: IllegalStateException) { }
    }

    @Test fun mechanismsAndGroupsAreReadFromTheReply() = runBlocking {
        val list = ModelInsightReasoner(Reply("""["ads","referrals"]""")).conventionalMechanisms(
            GoalModel("grow", emptyList(), emptyList(), emptyList(), emptyList(), emptyList()))
        assertEquals(listOf("ads", "referrals"), list)
        assertEquals(listOf(listOf(0, 1)),
            ModelInsightReasoner(Reply("""{"groups":[[0,1]]}""")).cluster(listOf("a", "b")))
    }

    @Test fun anUnreadableReplyIsAFailureForEveryJudgment() {
        val bad = ModelInsightReasoner(Reply("not json at all"))
        failsWith { bad.assessIntent(request) }
        failsWith { bad.understandGoal(request) }
        failsWith { bad.cluster(listOf("a", "b")) }
        failsWith { bad.judgeEvidence(Candidate("c1", "p", RawCandidate("t", "m", "", "", "")),
            Retrieved("S1", "https://a.example", "a.example", "t", 0L, Basis.PAGE_READ, "page")) }
    }

    @Test fun anEmptyReplyIsNotAPlainAnswer() {
        failsWith { ModelInsightReasoner(Reply("")).assessIntent(request) }
        assertNull(ModelTurn("  ").plainTextOrNull())
    }
}
