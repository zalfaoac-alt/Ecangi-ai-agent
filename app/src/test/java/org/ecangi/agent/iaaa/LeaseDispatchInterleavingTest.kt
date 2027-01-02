package org.ecangi.agent.iaaa

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.modules.WorkLease
import org.ecangi.agent.iaaa.governance.ActionGate
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Deterministic cut points in actual orchestrator/model gate, with no real network, storage, or provider. */
class LeaseDispatchInterleavingTest {
    private class Counter {
        var lease = true
        var modelCalls = 0
        var approvals = 0
        val portCalls = mutableListOf<String>()
        fun model(vararg calls: NativeToolCall, revokeOnReply: Boolean = false) = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                modelCalls++
                if (modelCalls == 1) {
                    if (revokeOnReply) lease = false
                    return ModelTurn(null, calls.toList())
                }
                return ModelTurn("Synthetic fixture finished.")
            }
        }
        fun port(name: String, revokeOnEffect: Boolean = false): NativeTool {
            val raw = object : NativeTool {
                override val definition = ToolDefinition(name, "Synthetic port", JSONObject().put("type", "object"))
                override suspend fun execute(arguments: JSONObject): String {
                    portCalls += name
                    if (revokeOnEffect) lease = false
                    return """{"success":true,"result":5,"results":[{"url":"https://example.invalid/fixture"}]}"""
                }
            }
            return if (ActionGate.categoryOf(name) != null) ActionGate.guard(raw, ToolPermission.READ_ONLY) else raw
        }
    }
    private val arithmetic = NativeToolCall("a", "arithmetic", """{"operation":"add","a":2,"b":3}""")
    private val web = NativeToolCall("b", "web_search", """{"query":"synthetic public fixture"}""")
    private val approvalCall = NativeToolCall("c", "fixture_approval", """{"value":"synthetic"}""")
    private val words = "Look up the synthetic public fixture and calculate two plus three."
    private suspend fun Counter.run(provider: LLMProvider, tools: List<NativeTool>,
                                    approval: ToolAuthorization = DenyAllAuthorizations()): AgentAnswer =
        withContext(WorkLease { lease } + PhoneIntents.Owner(words)) {
            NativeToolOrchestrator(provider, tools, tools.associate {
                it.definition.name to if (it.definition.name == "fixture_approval")
                    ToolPermission.APPROVAL_REQUIRED else ToolPermission.READ_ONLY
            }, approval, allowModules = false).run(words)
        }
    private fun cancelled(end: Throwable?) { assertTrue("Expected cancellation, got $end",
        end is CancellationException) }

    @Test fun revokedBeforeModelDoesNotDispatch() = runBlocking {
        val c = Counter().apply { lease = false }
        cancelled(runCatching { c.run(c.model(arithmetic), listOf(c.port("arithmetic"))) }.exceptionOrNull())
        assertEquals(0, c.modelCalls); assertEquals(emptyList<String>(), c.portCalls)
    }
    @Test fun revokedDuringModelReplyCannotDispatchArithmetic() = runBlocking {
        val c = Counter()
        val end = runCatching { c.run(c.model(arithmetic, revokeOnReply = true), listOf(c.port("arithmetic"))) }
            .exceptionOrNull()
        assertEquals("port after revocation", emptyList<String>(), c.portCalls)
        cancelled(end); assertEquals(1, c.modelCalls)
    }
    @Test fun revokedDuringModelReplyCannotDispatchGuardedWeb() = runBlocking {
        val c = Counter()
        val end = runCatching { c.run(c.model(web, revokeOnReply = true), listOf(c.port("web_search"))) }
            .exceptionOrNull()
        assertEquals("guarded port after revocation", emptyList<String>(), c.portCalls)
        cancelled(end); assertEquals(1, c.modelCalls)
    }
    @Test fun revocationWithinFirstBatchEffectPreventsSecond() = runBlocking {
        val c = Counter()
        val end = runCatching { c.run(c.model(arithmetic, web), listOf(c.port("arithmetic", true),
            c.port("web_search"))) }.exceptionOrNull()
        assertEquals(listOf("arithmetic"), c.portCalls)
        cancelled(end); assertEquals(1, c.modelCalls)
    }
    @Test fun approvalGivenAfterRevocationCannotDispatch() = runBlocking {
        val c = Counter()
        val approval = object : ToolAuthorization {
            override suspend fun approved(call: NativeToolCall, arguments: JSONObject): Boolean {
                c.approvals++; c.lease = false; return true
            }
        }
        val end = runCatching { c.run(c.model(approvalCall), listOf(c.port("fixture_approval")), approval) }
            .exceptionOrNull()
        assertEquals("approval must have been exercised", 1, c.approvals)
        assertEquals(emptyList<String>(), c.portCalls)
        cancelled(end)
    }
    @Test fun heldLeaseKeepsArithmeticAndGuardedWebUsable() = runBlocking {
        val c = Counter()
        c.run(c.model(arithmetic, web), listOf(c.port("arithmetic"), c.port("web_search")))
        assertEquals(listOf("arithmetic","web_search"), c.portCalls)
        assertEquals(2, c.modelCalls)
    }
    @Test fun explicitlyApprovedUnknownSyntheticPortWorksWithHeldLease() = runBlocking {
        val c = Counter()
        val approval = object : ToolAuthorization {
            override suspend fun approved(call: NativeToolCall, arguments: JSONObject): Boolean {
                c.approvals++; return true
            }
        }
        c.run(c.model(approvalCall), listOf(c.port("fixture_approval")), approval)
        assertEquals(1, c.approvals); assertEquals(listOf("fixture_approval"), c.portCalls)
    }
    @Test fun joinedLeaseCannotOutliveOuterRevocation() = runBlocking {
        var outer = true
        withContext(WorkLease { outer }) {
            val joined = WorkLease.joined { true }
            outer = false
            cancelled(runCatching { withContext(joined) { WorkLease.require() } }.exceptionOrNull())
        }
    }
    @Test fun joinedLeaseCannotOutliveInnerRevocation() = runBlocking {
        var inner = true
        withContext(WorkLease { true }) {
            val joined = WorkLease.joined { inner }
            inner = false
            cancelled(runCatching { withContext(joined) { WorkLease.require() } }.exceptionOrNull())
        }
    }
    @Test fun transportRetryAfterRevocationNeverCallsRawProviderAgain() = runBlocking {
        val c = Counter()
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                c.modelCalls++; c.lease = false
                throw java.net.SocketTimeoutException("synthetic timed out")
            }
        }
        val end = runCatching { withContext(WorkLease { c.lease }) {
            ModelTransportRetry.complete(provider, JSONArray(), JSONArray(), "none", networkDelays=listOf(0L))
        } }.exceptionOrNull()
        cancelled(end); assertEquals(1,c.modelCalls)
    }
}
