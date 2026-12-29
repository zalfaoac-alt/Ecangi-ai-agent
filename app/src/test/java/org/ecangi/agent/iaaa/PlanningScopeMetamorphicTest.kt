package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Meaning-preserving variants must share the same actual dispatch boundary. */
class PlanningScopeMetamorphicTest {
    private fun probe(name: String, invocations: MutableList<String>) = object : NativeTool {
        override val definition = ToolDefinition(name, "Synthetic dispatch boundary", JSONObject("{}"))
        override suspend fun execute(arguments: JSONObject): String {
            invocations += name
            return """{"ok":true}"""
        }
    }
    private class Model : LLMProvider {
        private var first = true
        val definitions = mutableSetOf<String>()
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            for (i in 0 until tools.length()) definitions += tools.getJSONObject(i).getJSONObject("function").getString("name")
            if (first) {
                first = false
                return ModelTurn(null, listOf(NativeToolCall("synthetic","project_update","{}")))
            }
            return ModelTurn("""{"mode":"chat","answer":"Synthetic result.","citations":[]}""")
        }
    }
    @Test fun equivalentPlanningLimitsBlockTheSameNativeWriteAcrossLanguagesButDataLimitsDoNot() {
        val plans = listOf("Only plan the project.", "Outline the project only.", "Prepare a plan on paper.",
            "Prépare un plan sur papier seulement.", "ضع خطة على الورق فقط.", "خطط فقط.")
        val direct = listOf("Create the project.", "Create the project using only these supplied data.",
            "Crée le projet uniquement à partir des données fournies.", "أنشئ المشروع من المعطيات فقط.")
        for ((questions, expected) in listOf(plans to false, direct to true)) {
            for (question in questions) {
                val invocations = mutableListOf<String>()
                val model = Model()
                val answer = runBlocking(PhoneIntents.Owner(question)) {
                    NativeToolOrchestrator(model, listOf(probe("project_update", invocations)),
                        mapOf("project_update" to ToolPermission.READ_ONLY), allowModules = false)
                        .run(question, envelopeMode = true)
                }
                assertEquals(question, expected, "project_update" in model.definitions)
                assertEquals(question, if (expected) listOf("project_update") else emptyList<String>(), invocations)
                assertEquals(question, expected, answer.toolResults.single { it.name == "project_update" }.success)
            }
        }
    }
}
