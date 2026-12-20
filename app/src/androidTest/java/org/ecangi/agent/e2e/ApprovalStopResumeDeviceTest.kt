package org.ecangi.agent.e2e

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.council.CouncilMember
import org.ecangi.agent.iaaa.council.CouncilModule
import org.ecangi.agent.iaaa.modules.ModuleAuditLog
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** On Android: an approval card shown before a disable and re-enable sends nothing; a new card works. */
class ApprovalStopResumeDeviceTest {
    private class Script(private val call: NativeToolCall) : LLMProvider {
        private var round = 0
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
            if (round++ == 0) ModelTurn(null, listOf(call)) else ModelTurn("done")
    }

    private fun registry(): ModuleRegistry {
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
            "stop-resume-" + System.nanoTime()).apply { mkdirs() }
        return ModuleRegistry(File(dir, "state.json"), ModuleAuditLog(File(dir, "audit.jsonl")))
    }

    private fun call(question: String) =
        NativeToolCall("1", "council_ask", JSONObject().put("question", question).toString())

    @Test fun aStaleApprovalSendsNothingAndAFreshOneWorksAfterResume() = runBlocking {
        val asked = mutableListOf<String>()
        val registry = registry()
        registry.register(CouncilModule(listOf(CouncilMember.of("A") { asked += it; "x" })))
        assertTrue(registry.setEnabled(CouncilModule.ID, true, confirmed = true))
        val approval = SessionToolApproval()
        val stale = async(Dispatchers.Default + PhoneIntents.Owner("ask the council")) {
            NativeToolOrchestrator(Script(call("what is two plus two?")), emptyList(), emptyMap(), approval,
                moduleRegistry = registry).run("ask")
        }
        val shown = withTimeout(10_000) { approval.pending.first { it != null } }!!
        registry.setEnabled(CouncilModule.ID, false)
        registry.setEnabled(CouncilModule.ID, true, confirmed = true)
        approval.decide(shown.id, true)
        assertEquals("MODULE_DISABLED", stale.await().toolResults.single().output)
        assertTrue("nothing left the phone", asked.isEmpty())

        val fresh = async(Dispatchers.Default + PhoneIntents.Owner("ask the council again")) {
            NativeToolOrchestrator(Script(call("what is three plus three?")), emptyList(), emptyMap(), approval,
                moduleRegistry = registry).run("ask")
        }
        val card = withTimeout(10_000) { approval.pending.first { it != null && it.id != shown.id } }!!
        approval.decide(card.id, true)
        assertTrue(fresh.await().toolResults.single().success)
        assertEquals(listOf("what is three plus three?"), asked)
    }

    @Test fun aDisabledModuleIsRefusedAndSendsNothing() = runBlocking {
        val asked = mutableListOf<String>()
        val registry = registry()
        registry.register(CouncilModule(listOf(CouncilMember.of("A") { asked += it; "x" })))
        assertTrue(registry.setEnabled(CouncilModule.ID, true, confirmed = true))
        registry.setEnabled(CouncilModule.ID, false)
        val approval = SessionToolApproval()
        val off = withTimeout(10_000) {
            async(Dispatchers.Default + PhoneIntents.Owner("ask the council")) {
                NativeToolOrchestrator(Script(call("what is one plus one?")), emptyList(), emptyMap(), approval,
                    moduleRegistry = registry).run("ask")
            }.await()
        }
        assertTrue(!off.toolResults.single().success)
        assertTrue(asked.isEmpty())
    }
}
