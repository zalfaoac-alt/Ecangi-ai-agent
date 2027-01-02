package org.ecangi.agent.iaaa.cognitionruntime

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.*
import org.ecangi.agent.iaaa.deepmemory.ChatProject
import org.ecangi.agent.iaaa.improve.HistoryJournal
import org.ecangi.agent.iaaa.improve.ImprovementHistory
import org.ecangi.agent.iaaa.learning.LearningModule
import org.ecangi.agent.iaaa.modules.ModuleAuditLog
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Actual P15→P16→P17 orchestration; a failed durable write cannot produce a proposal/discovery receipt. */
class CognitionFaultBridgeTest {
    @get:Rule val tmp = TemporaryFolder()
    @Test fun failedP16JournalPublicationCannotFeedAFalseP17Discovery() = runBlocking {
        val r = ModuleRegistry(File(tmp.root,"state.json"), ModuleAuditLog(File(tmp.root,"audit.jsonl")))
        r.register(LearningModule()); r.enableByDefault(LearningModule.ID)
        val initial = ImprovementHistory.initialize(ControlledLab.baseline)
        val original = HistoryJournal.Snapshot(initial.records, initial.anchor)
        var attempts = 0
        val journal = object : HistoryJournal {
            override fun read() = original
            override fun append(expected: ImprovementHistory.Anchor, next: ImprovementHistory): Boolean {
                attempts++
                return false
            }
        }
        r.register(CognitionModule(r, { "FREE_ONLY:1" }, { error("not authorized to read other projects") },
            { journal }))
        r.enableByDefault(CognitionModule.ID)
        val question = "125 * 16"
        var outer = 0
        var inner = 0
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                if (toolChoice == "none") {
                    val number = if (++inner == 1) "2001" else "2000"
                    return ModelTurn(JSONObject().put("answer", number).put("assumptions", JSONArray()).toString())
                }
                return when (++outer) {
                    1 -> ModelTurn(null, listOf(NativeToolCall("reason","advanced_reason","""{"kind":"CALCULATION","stakes":"LOW"}""")))
                    2 -> ModelTurn(null, listOf(NativeToolCall("improve","controlled_improvement","{}")))
                    3 -> ModelTurn(null, listOf(NativeToolCall("discover","discovery_trial","{}")))
                    else -> ModelTurn("finished")
                }
            }
        }
        val auth = object : ToolAuthorization {
            override suspend fun approved(call: NativeToolCall, arguments: JSONObject) = true
        }
        val reply = withContext(PhoneIntents.Owner(question) + ChatProject("synthetic-project")) {
            NativeToolOrchestrator(provider, emptyList(), emptyMap(), auth, moduleRegistry=r).run(question)
        }
        assertEquals(listOf("advanced_reason","controlled_improvement","discovery_trial"),reply.toolResults.map {
            it.name })
        assertEquals("VERIFIED",JSONObject(reply.toolResults[0].output).getString("status"))
        val failed = JSONObject(reply.toolResults[1].output)
        assertTrue("actual journal publication attempted", attempts > 0)
        assertFalse(failed.optBoolean("ok"))
        assertFalse(failed.optBoolean("applied"))
        assertNotEquals("PROPOSED",failed.optString("status"))
        assertEquals(original.anchor,journal.read().anchor)
        assertEquals(original.records,journal.read().records)
        assertEquals("NO_CURRENT_TYPED_HYPOTHESIS",JSONObject(reply.toolResults[2].output).getString("code"))
    }
}
