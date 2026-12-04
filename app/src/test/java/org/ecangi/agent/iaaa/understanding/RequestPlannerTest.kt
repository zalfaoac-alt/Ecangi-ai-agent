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
    @Test fun scopeOnlyCorrectionAndARequestNeedingARealNameRemainDifferent() = runBlocking {
        val corrected = """{"decision":"ANSWER","scope":"LOCAL","steps":[{"intent":"CORRECT","target":"new branch, this list only"}],
            "order":[],"constraints":["CURRENT_TURN_ONLY","DO_NOT_PERSIST"],"context":"SAVED","contradiction":true}"""
        val askForMissingName = """{"decision":"CLARIFY","scope":"LOCAL","steps":[{"intent":"CLARIFY","target":"name of replacement branch"}],
            "order":[],"constraints":["DO_NOT_PERSIST"],"context":"SAVED","contradiction":true,"clarify_question":"What is the branch name?"}"""
        val only = RequestPlanner(Scripted(corrected)).plan(RequestPlanner.Turn(
            "Use the replacement branch for this list only. Do not save this.", confirmed = listOf("branch: prior location")))
        val deliver = RequestPlanner(Scripted(askForMissingName)).plan(RequestPlanner.Turn(
            "Publish the list for the replacement branch now, with its full legal name.", confirmed = listOf("branch: prior location")))
        assertEquals(RequestPlan.Decision.ANSWER, only.decision)
        assertEquals(RequestPlan.Intent.CORRECT, only.steps.single().intent)
        assertFalse(RequestUnderstanding.allowsMemoryLearning(only, "Use this branch for today."))
        assertTrue(only.tools.isEmpty())
        assertEquals(RequestPlan.Decision.CLARIFY, deliver.decision)
        assertTrue(deliver.tools.isEmpty())
    }

    @Test fun duplicatePlanCallsAndTruncatedPlansAreNeverAcceptedEvenWithValidJson() = runBlocking {
        val call = NativeToolCall("1", RequestPlan.TOOL, plan)
        val rejected = listOf(ModelTurn(null, listOf(call, call.copy(id = "2")), finishReason = "tool_calls"),
            ModelTurn(null, listOf(call), finishReason = "length"))
        var attempts = 0
        val fake = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn = rejected[attempts++]
        }
        assertFalse(RequestPlanner(fake).plan(RequestPlanner.Turn("draft a note")).fromModel)
        assertEquals(2, attempts)
    }

}
