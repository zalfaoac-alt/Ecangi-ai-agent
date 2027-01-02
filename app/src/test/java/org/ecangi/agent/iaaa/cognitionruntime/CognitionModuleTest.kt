package org.ecangi.agent.iaaa.cognitionruntime

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.*
import org.ecangi.agent.iaaa.deepmemory.ChatProject
import org.ecangi.agent.iaaa.modules.ModuleAuditLog
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import org.ecangi.agent.iaaa.creative.*

class CognitionModuleTest {
    private fun registry(): ModuleRegistry {
        val dir = Files.createTempDirectory("cognition-registry").toFile()
        val r = ModuleRegistry(File(dir, "state.json"), ModuleAuditLog(File(dir, "audit.jsonl")))
        r.register(CognitionModule(r, { "FREE_ONLY" }, { emptyList() }, { null }))
        r.enableByDefault(CognitionModule.ID)
        return r
    }

    private val approveAdvancedOnly = object : ToolAuthorization {
        override suspend fun approved(call: NativeToolCall, arguments: JSONObject) = call.name == CognitionModule.REASON
    }

    @Test fun actualOrchestratorRoutesTheOwnerQuestionThroughP15WithoutTools() = runBlocking {
        val r = registry()
        val exact = "Compare the two supplied logic scenarios"
        var outer = 0
        var inner = 0
        val p = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                if (toolChoice == "none") {
                    inner++
                    assertEquals(0, tools.length())
                    assertEquals(exact, messages.getJSONObject(1).getString("content"))
                    return ModelTurn("""{"answer":"A","assumptions":[]}""", finishReason = "stop")
                }
                outer++
                return if (outer == 1) ModelTurn(null, listOf(NativeToolCall("c1", "advanced_reason",
                    """{"kind":"LOGIC","stakes":"LOW"}"""))) else ModelTurn("analysis complete")
            }
        }
        val answer = withContext(PhoneIntents.Owner(exact) + ChatProject("")) {
            NativeToolOrchestrator(p, emptyList(), emptyMap(), approveAdvancedOnly, moduleRegistry = r).run(exact)
        }
        assertEquals(1, answer.toolResults.size)
        assertEquals("advanced_reason", answer.toolResults.single().name)
        val receipt = JSONObject(answer.toolResults.single().output)
        assertTrue(receipt.getBoolean("ok"))
        assertNotEquals("VERIFIED", receipt.getString("status"))
        assertEquals("A", receipt.getString("answer"))
        assertTrue(inner in 1..3)
    }

    @Test fun allThreeToolsAreExposedAndDisableRemovesThem() {
        val r = registry()
        assertEquals(setOf("advanced_reason","controlled_improvement","discovery_trial"),
            r.enabledTools().map { it.tool.definition.name }.toSet())
        assertEquals(ToolPermission.APPROVAL_REQUIRED,
            r.enabledTools().single { it.tool.definition.name == "controlled_improvement" }.permission)
        assertTrue(r.setEnabled(CognitionModule.ID, false))
        assertTrue(r.enabledTools().isEmpty())
    }

    @Test fun currentP15DecisiveRefutationReachesP16WithoutReadingOtherProjects() = runBlocking {
        val dir = Files.createTempDirectory("cognition-pipeline").toFile()
        val r = ModuleRegistry(File(dir, "state.json"), ModuleAuditLog(File(dir, "audit.jsonl")))
        r.register(org.ecangi.agent.iaaa.learning.LearningModule())
        r.enableByDefault(org.ecangi.agent.iaaa.learning.LearningModule.ID)
        var globalReads = 0
        val initial = org.ecangi.agent.iaaa.improve.ImprovementHistory.initialize(ControlledLab.baseline)
        var snapshot = org.ecangi.agent.iaaa.improve.HistoryJournal.Snapshot(initial.records, initial.anchor)
        val journal = object : org.ecangi.agent.iaaa.improve.HistoryJournal {
            override fun read() = snapshot
            override fun append(expected: org.ecangi.agent.iaaa.improve.ImprovementHistory.Anchor,
                                next: org.ecangi.agent.iaaa.improve.ImprovementHistory): Boolean {
                if (snapshot.anchor != expected) return false
                snapshot = org.ecangi.agent.iaaa.improve.HistoryJournal.Snapshot(next.records, next.anchor)
                return true
            }
        }
        r.register(CognitionModule(r, { "FREE_ONLY:1" }, { globalReads++; error("cross-project read") }, { journal }))
        r.enableByDefault(CognitionModule.ID)
        val question = "125 * 16"
        var outer = 0
        var inner = 0
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                if (toolChoice == "none") {
                    inner++
                    val number = if (inner == 1) "2001" else "2000"
                    return ModelTurn(JSONObject().put("answer", number).put("assumptions", JSONArray()).toString())
                }
                outer++
                return when (outer) {
                    1 -> ModelTurn(null, listOf(NativeToolCall("p15", "advanced_reason",
                        """{"kind":"CALCULATION","stakes":"LOW"}""")))
                    2 -> ModelTurn(null, listOf(NativeToolCall("p16", "controlled_improvement", "{}")))
                    3 -> ModelTurn(null, listOf(NativeToolCall("p17", "discovery_trial", "{}")))
                    else -> ModelTurn("done")
                }
            }
        }
        val approval = object : ToolAuthorization {
            override suspend fun approved(call: NativeToolCall, arguments: JSONObject) = true
        }
        val result = withContext(PhoneIntents.Owner(question) + ChatProject("only-this-project")) {
            NativeToolOrchestrator(provider, emptyList(), emptyMap(), approval, moduleRegistry = r).run(question)
        }
        assertEquals(listOf("advanced_reason", "controlled_improvement", "discovery_trial"),
            result.toolResults.map { it.name })
        assertEquals("VERIFIED", JSONObject(result.toolResults[0].output).getString("status"))
        val review = JSONObject(result.toolResults[1].output)
        assertEquals("SYNTHETIC_OFFLINE_ONLY", review.getString("scope"))
        assertFalse(review.getBoolean("applied"))
        assertTrue(snapshot.records.size >= 2)
        assertEquals(0, globalReads)
        assertEquals(ControlledLab.baseline,
            org.ecangi.agent.iaaa.improve.ImprovementHistory.restore(snapshot.records, snapshot.anchor)!!.active())
        val discovery = JSONObject(result.toolResults[2].output)
        if (review.getString("status") == "PROPOSED")
            assertEquals("OFFLINE_SIMULATION_OR_NOT_TESTED", discovery.getString("scope"))
        else assertEquals("NO_CURRENT_TYPED_HYPOTHESIS", discovery.getString("code"))
    }

    @Test fun prematureP16AndP17CanExecuteOnceAfterTheirPrerequisitesArrive() = runBlocking {
        val dir = Files.createTempDirectory("cognition-pipeline").toFile()
        val r = ModuleRegistry(File(dir, "state.json"), ModuleAuditLog(File(dir, "audit.jsonl")))
        r.register(org.ecangi.agent.iaaa.learning.LearningModule())
        r.enableByDefault(org.ecangi.agent.iaaa.learning.LearningModule.ID)
        var globalReads = 0
        val initial = org.ecangi.agent.iaaa.improve.ImprovementHistory.initialize(ControlledLab.baseline)
        var snapshot = org.ecangi.agent.iaaa.improve.HistoryJournal.Snapshot(initial.records, initial.anchor)
        val journal = object : org.ecangi.agent.iaaa.improve.HistoryJournal {
            override fun read() = snapshot
            override fun append(expected: org.ecangi.agent.iaaa.improve.ImprovementHistory.Anchor,
                                next: org.ecangi.agent.iaaa.improve.ImprovementHistory): Boolean {
                if (snapshot.anchor != expected) return false
                snapshot = org.ecangi.agent.iaaa.improve.HistoryJournal.Snapshot(next.records, next.anchor)
                return true
            }
        }
        r.register(CognitionModule(r, { "FREE_ONLY:1" }, { globalReads++; error("cross-project read") }, { journal }))
        r.enableByDefault(CognitionModule.ID)
        val question = "125 * 16"
        var outer = 0
        var inner = 0
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                if (toolChoice == "none") {
                    inner++
                    val number = if (inner == 1) "2001" else "2000"
                    return ModelTurn(JSONObject().put("answer", number).put("assumptions", JSONArray()).toString())
                }
                outer++
                return when (outer) {
                    1 -> ModelTurn(null, listOf(NativeToolCall("early-p16", "controlled_improvement", "{}")))
                    2 -> ModelTurn(null, listOf(NativeToolCall("early-p17", "discovery_trial", "{}")))
                    3 -> ModelTurn(null, listOf(NativeToolCall("p15", "advanced_reason",
                        """{"kind":"CALCULATION","stakes":"LOW"}""")))
                    4 -> ModelTurn(null, listOf(NativeToolCall("p16", "controlled_improvement", "{}")))
                    5 -> ModelTurn(null, listOf(NativeToolCall("p17", "discovery_trial", "{}")))
                    6 -> ModelTurn(null, listOf(NativeToolCall("repeat-p16", "controlled_improvement", "{}")))
                    else -> ModelTurn("done")
                }
            }
        }
        val approval = object : ToolAuthorization {
            override suspend fun approved(call: NativeToolCall, arguments: JSONObject) = true
        }
        val result = withContext(PhoneIntents.Owner(question) + ChatProject("only-this-project")) {
            NativeToolOrchestrator(provider, emptyList(), emptyMap(), approval, moduleRegistry = r).run(question)
        }
        assertEquals(listOf("controlled_improvement", "discovery_trial", "advanced_reason",
            "controlled_improvement", "discovery_trial", "controlled_improvement"), result.toolResults.map { it.name })
        assertEquals("NO_ELIGIBLE_WEAKNESS_IN_SCOPE", JSONObject(result.toolResults[0].output).getString("code"))
        assertEquals("NO_CURRENT_TYPED_HYPOTHESIS", JSONObject(result.toolResults[1].output).getString("code"))
        assertEquals("VERIFIED", JSONObject(result.toolResults[2].output).getString("status"))
        val review = JSONObject(result.toolResults[3].output)
        assertEquals("SYNTHETIC_OFFLINE_ONLY", review.getString("scope"))
        assertFalse(review.getBoolean("applied"))
        assertTrue(snapshot.records.size >= 2)
        assertEquals(0, globalReads)
        assertEquals(ControlledLab.baseline,
            org.ecangi.agent.iaaa.improve.ImprovementHistory.restore(snapshot.records, snapshot.anchor)!!.active())
        if (review.getString("status") == "PROPOSED") {
            val discovery = JSONObject(result.toolResults[4].output)
            assertEquals("OFFLINE_SIMULATION_OR_NOT_TESTED", discovery.getString("scope"))
        } else {
            assertEquals("DUPLICATE_READ_CALL", result.toolResults[4].output)
        }
        assertEquals("ALREADY_RUN_THIS_TURN", JSONObject(result.toolResults[5].output).getString("code"))
    }


    @Test fun unsolicitedAdvancedReasoningCannotDispatchAdditionalProviderCalls() = runBlocking {
        val r = registry()
        val exact = "Hello"
        var outer = 0
        var inner = 0
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                if (messages.optJSONObject(0)?.optString("content").orEmpty()
                        .contains("End with one JSON object and nothing after it")) {
                    inner++
                    return ModelTurn("""{"answer":"A","assumptions":[]}""", finishReason = "stop")
                }
                outer++
                return if (outer == 1) ModelTurn(null, listOf(NativeToolCall("unsolicited", "advanced_reason",
                    """{"kind":"LOGIC","stakes":"LOW"}"""))) else ModelTurn("Hello")
            }
        }
        val result = withContext(PhoneIntents.Owner(exact) + ChatProject("")) {
            NativeToolOrchestrator(provider, emptyList(), emptyMap(), moduleRegistry = r).run(exact)
        }
        assertEquals(0, inner)
        assertFalse(result.toolResults.single().success)
    }


    @Test fun discoveryRetriesOnlyAfterTypedInsightArrivesEvenWithIdenticalArguments() = runBlocking {
        val r = registry()
        val exact = "Evaluate a new synthetic hypothesis"
        val item = InsightItem("Idea", "mechanism", "reason", emptyList(), "step", "risk",
            PreMortem("cause", "step", "gap"), PriorArt.INSUFFICIENT_SEARCH, ClaimKind.HYPOTHESIS,
            emptyList(), emptyList(), 0, 0)
        val outcome = InsightOutcome(Status.COMPLETE, true, null, listOf(item), emptyList(), emptyList(),
            emptyList(), emptyList(), emptyList(), Usage(0, 0, 0, 0), emptyList())
        val insight = object : NativeTool {
            override val definition = ToolDefinition("creative_insight", "Synthetic typed fixture",
                JSONObject("""{"type":"object","properties":{},"additionalProperties":false}"""))
            override suspend fun execute(arguments: JSONObject): String {
                requireNotNull(kotlin.coroutines.coroutineContext[CognitionTurn]).recordInsights(outcome)
                return """{"ok":true}"""
            }
        }
        var round = 0
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                val call = when (++round) {
                    1 -> NativeToolCall("early", CognitionModule.DISCOVER, "{}")
                    2 -> NativeToolCall("still-early", CognitionModule.DISCOVER, "{}")
                    3 -> NativeToolCall("insight", "creative_insight", "{}")
                    4 -> NativeToolCall("ready", CognitionModule.DISCOVER, "{}")
                    5 -> NativeToolCall("duplicate", CognitionModule.DISCOVER, "{}")
                    else -> null
                }
                return if (call == null) ModelTurn("done") else ModelTurn(null, listOf(call))
            }
        }
        val answer = withContext(PhoneIntents.Owner(exact) + ChatProject("")) {
            NativeToolOrchestrator(provider, listOf(insight), mapOf("creative_insight" to ToolPermission.READ_ONLY),
                moduleRegistry = r).run(exact)
        }
        assertEquals(5, answer.toolResults.size)
        assertEquals("NO_CURRENT_TYPED_HYPOTHESIS", JSONObject(answer.toolResults[0].output).getString("code"))
        assertEquals("DUPLICATE_READ_CALL", answer.toolResults[1].output)
        assertTrue("typed insight receipt: ${answer.toolResults[2].output}", answer.toolResults[2].success)
        assertTrue("discovery receipt: ${answer.toolResults[3].output}", answer.toolResults[3].success)
        val ready = JSONObject(answer.toolResults[3].output)
        assertTrue(ready.getBoolean("ok"))
        assertEquals(0, ready.getInt("trials"))
        assertEquals("NOT_TESTED", ready.getJSONArray("findings").getJSONObject(0).getString("outcome"))
        assertEquals("DUPLICATE_READ_CALL", answer.toolResults[4].output)
    }

    @Test fun turnInvalidationPreventsNewReasoningEvenWhenModuleRemainsEnabled() = runBlocking {
        val r = registry()
        var valid = true
        var calls = 0
        val p = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                calls++
                if (calls == 1) {
                    valid = false
                    return ModelTurn(null, listOf(NativeToolCall("stale", "advanced_reason",
                        """{"kind":"LOGIC","stakes":"LOW"}""")))
                }
                assertNotEquals("none", toolChoice)
                return ModelTurn("done")
            }
        }
        val result = withContext(PhoneIntents.Owner("reason now") + ChatProject("")) {
            NativeToolOrchestrator(p, emptyList(), emptyMap(), approveAdvancedOnly, moduleRegistry = r,
                cognitionCurrent = { valid }).run("reason now")
        }
        assertEquals(2, calls)
        assertEquals("COGNITION_NOT_PERMITTED", JSONObject(result.toolResults.single().output).getString("code"))
    }
}
