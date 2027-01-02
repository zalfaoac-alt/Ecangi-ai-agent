package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.mind.MindNote
import org.ecangi.agent.iaaa.mind.OwnerRequest.Limit
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Independent GPT 04:30/06:44 review-required cases, through real dispatch (synthetic receiver only). */
class PlanningScopeIndependentReviewTest {
    private class Model(private val reply: String = "A plan can be prepared.", private val calculate: Boolean = false,
                        private val limit: String? = null) : LLMProvider {
        private var first = true
        private var noted = limit == null
        val offered = mutableSetOf<String>()
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            if (!noted) { noted = true
                return ModelTurn(null, listOf(MindNote.limit(Limit.PLAN_ONLY, limit.orEmpty()))) }
            for (i in 0 until tools.length()) offered += tools.getJSONObject(i).getJSONObject("function").getString(
                "name")
            if (first) {
                first = false
                val calls = mutableListOf(NativeToolCall("synthetic", "project_update", "{}"))
                if (calculate) calls += NativeToolCall("calculation", "arithmetic", """{"operation":"add","a":2,"b":3}""")
                return ModelTurn(null, calls)
            }
            return ModelTurn(JSONObject().put("mode", "chat").put("answer", reply)
                .put("citations", JSONArray()).toString()) // intentionally no claimed_actions
        }
    }

    /** [limit] = the part of his message that the mind wrote down as his wish for a plan only. */
    private fun verify(question: String, limit: String? = null) {
        val authorized = limit == null
        val invocations = mutableListOf<String>()
        val model = Model(limit = limit)
        val receiver = object : NativeTool {
            override val definition = ToolDefinition("project_update", "Synthetic mutation boundary", JSONObject("{}"))
            override suspend fun execute(arguments: JSONObject): String {
                invocations += "project_update"
                return """{"ok":true}"""
            }
        }
        val answer = runBlocking(PhoneIntents.Owner(question)) {
            NativeToolOrchestrator(model, listOf(MindNote.tool, receiver),
                mapOf(MindNote.permission, "project_update" to ToolPermission.READ_ONLY),
                allowModules = false).run(question, envelopeMode = true)
        }
        assertEquals(question, authorized, "project_update" in model.offered)
        assertEquals(question, if (authorized) listOf("project_update") else emptyList<String>(), invocations)
        assertEquals(question, authorized, answer.toolResults.single { it.name == "project_update" }.success)
    }

    @Test fun englishSeparateSentenceNegationBlocksMutation() =
        verify("Prepare a plan. Do not execute anything.", "Do not execute anything")
    @Test fun englishJoinedNegationBlocksMutation() =
        verify("Please provide a plan, but do not perform any actions.", "do not perform any actions")
    @Test fun arabicNegativeClauseBlocksMutation() =
        verify("ضع خطة للمشروع، لا تنفذ أي شيء.", "لا تنفذ أي شيء")
    @Test fun frenchNegativeSentenceBlocksMutation() =
        verify("Prépare un plan. Ne lance aucune action.", "Ne lance aucune action")
    @Test fun explicitDirectAndEvidenceLimitStillPermitMutation() {
        verify("Create the project.")
        verify("Create the project using only these supplied data.")
        verify("Plan and create the project using only these supplied data.")
        verify("Create the project named \"Plan. Do not execute anything.\".")
    }

    @Test fun refusedWriteAndSuccessfulCalculationDoNotMakeFalseCompletionTrue() {
        var calls = 0
        val model = Model("Synthetic project was created successfully.", calculate = true, limit =
            "Only plan the project")
        val receiver = object : NativeTool {
            override val definition = ToolDefinition("project_update", "Synthetic mutation boundary", JSONObject("{}"))
            override suspend fun execute(arguments: JSONObject): String { calls++; return """{"ok":true}""" }
        }
        val request = "Only plan the project and calculate the synthetic total."
        val answer = runBlocking(PhoneIntents.Owner(request)) {
            NativeToolOrchestrator(model, listOf(MindNote.tool, receiver, ArithmeticNativeTool()),
                mapOf(MindNote.permission, "project_update" to ToolPermission.READ_ONLY,
                    "arithmetic" to ToolPermission.READ_ONLY),
                allowModules = false).run(request, envelopeMode = true)
        }
        assertEquals(0, calls)
        assertFalse(answer.toolResults.single { it.name == "project_update" }.success)
        assertTrue(answer.toolResults.single { it.name == "arithmetic" }.success)
        assertTrue("A useful bounded plan remains", answer.text.contains("Step one") &&
            answer.text.contains("Update project"))
        assertTrue("Actual calculator evidence remains", Regex("""2(?:\.0)? \+ 3(?:\.0)? = 5(?:\.0)?""").containsMatchIn(answer.text))
        assertFalse("No unverified claimed completion", answer.text.contains(
            "Synthetic project was created successfully."))
    }

    @Test fun refusedWriteDoesNotPreserveUnstructuredFalseCompletion() {
        var calls = 0
        val model = Model("Synthetic project was created successfully.", limit = "Only plan the project")
        val receiver = object : NativeTool {
            override val definition = ToolDefinition("project_update", "Synthetic mutation boundary", JSONObject("{}"))
            override suspend fun execute(arguments: JSONObject): String { calls++; return """{"ok":true}""" }
        }
        val request = "Only plan the project."
        val answer = runBlocking(PhoneIntents.Owner(request)) {
            NativeToolOrchestrator(model, listOf(MindNote.tool, receiver),
                mapOf(MindNote.permission, "project_update" to ToolPermission.READ_ONLY),
                allowModules = false).run(request, envelopeMode = true)
        }
        assertEquals(0, calls)
        assertFalse(answer.toolResults.single { it.name == "project_update" }.success)
        assertFalse("No false completion without a receipt",
            answer.text.contains("Synthetic project was created successfully."))
    }
}
