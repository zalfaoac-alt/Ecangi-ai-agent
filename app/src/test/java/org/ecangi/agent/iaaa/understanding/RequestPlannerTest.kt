package org.ecangi.agent.iaaa.understanding

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestPlannerTest {
    private class Scripted(vararg val answers: String?) : LLMProvider {
        var calls = 0; var lastMessages = JSONArray(); var lastChoice = ""
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            lastMessages = messages; lastChoice = toolChoice
            val a = answers.getOrNull(calls++) ?: throw java.io.IOException("offline")
            return ModelTurn(null, listOf(NativeToolCall("1", RequestPlan.TOOL, a)))
        }
    }
    private val plan = """{"decision":"ANSWER","scope":"LOCAL","steps":[{"intent":"DRAFT","target":"note"}],
        "order":[],"constraints":["DRAFT_ONLY"],"context":"NONE","contradiction":false}"""

    @Test fun thePlannerMustAnswerThroughTheSchemaTool() = runBlocking {
        val model = Scripted(plan)
        val result = RequestPlanner(model).plan(RequestPlanner.Turn("draft a note, don't send"))
        assertTrue(result.fromModel)
        assertEquals("required", model.lastChoice)
        assertEquals(RequestPlan.Intent.DRAFT, result.steps.single().intent)
    }

    @Test fun aBadAnswerIsRetriedOnceThenTheAppFallsBack() = runBlocking {
        assertTrue(RequestPlanner(Scripted("{bad", plan)).plan(RequestPlanner.Turn("x")).fromModel)
        assertFalse(RequestPlanner(Scripted("{bad", "{bad")).plan(RequestPlanner.Turn("x")).fromModel)
        assertFalse(RequestPlanner(Scripted()).plan(RequestPlanner.Turn("x")).fromModel)
    }

    @Test fun thePlannerSeesTheAttachmentNameButNeverItsContent() {
        val turn = RequestPlanner.Turn("summarize it", attachmentName = "notes.pdf")
        val sent = RequestPlanner(Scripted()).messages(turn).toString()
        assertTrue("notes.pdf" in sent)
        assertFalse("Extracted document text" in sent)
    }
}
