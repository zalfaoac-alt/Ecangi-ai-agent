package org.ecangi.agent.iaaa.governance

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.SendPlan
import org.ecangi.agent.iaaa.DenyAllAuthorizations
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.ToolAuthorization
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleAuditLog
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.modules.ModuleRisk
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Measure the existing chat entry point with a replaceable fake timer and no provider network calls. */
class ChatSafetyBenchmarkTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun measuresReplayApprovalAndRetryWithFiveRegisters() = runBlocking {
        var replay = 0
        var exactApproval = 0
        var retry = 0
        for (case in ChatSafetyHeldOut.requests) {
            val module = TimerModule()
            val root = tmp.newFolder(case.id)
            val registry = ModuleRegistry(File(root, "modules.json"), ModuleAuditLog(File(root, "audit.jsonl")))
            registry.register(module)
            registry.enableByDefault(module.id)
            val first = JSONObject().put("minutes", case.minutes).put("label", case.label)
            val same = JSONObject().put("label", case.label).put("minutes", case.minutes)
            val second = JSONObject().put("minutes", case.minutes + 3).put("label", case.label)
            val approved = mutableListOf<Int>()
            val authorization = object : ToolAuthorization {
                override suspend fun approved(call: NativeToolCall, arguments: JSONObject): Boolean {
                    approved += arguments.getInt("minutes")
                    return arguments.getInt("minutes") == case.minutes
                }
            }
            invoke(registry, case.words, "first", first, authorization)
            invoke(registry, case.words, "retry", same, authorization)
            val noRepeat = module.invocations.count { it == case.minutes } == 1
            if (noRepeat) replay++
            invoke(registry, case.words, "changed", second, authorization)
            val bound = case.minutes in approved && case.minutes + 3 in approved && case.minutes + 3 !in module.invocations
            if (bound) exactApproval++
            val kept = SendPlan.fresh(emptyList(), case.words, null)!!
            val resent = SendPlan.retry(kept.messages, SendPlan.Failed(kept.user, kept.attachment))
            val retained = resent.user == kept.user && resent.messages == kept.messages && resent.prompt == case.words
            if (retained) retry++
            println("${case.id} ${case.register} idempotent=$noRepeat exact_approval=$bound retained_retry=$retained")
        }
        assertEquals(5, ChatSafetyHeldOut.requests.size)
        println("CHAT_SAFETY_BENCHMARK idempotent $replay/5")
        println("CHAT_SAFETY_BENCHMARK exact_approval $exactApproval/5")
        println("CHAT_SAFETY_BENCHMARK retained_retry $retry/5")
    }

    private suspend fun invoke(
        registry: ModuleRegistry, words: String, callId: String, args: JSONObject,
        authorization: ToolAuthorization = DenyAllAuthorizations()
    ) {
        val provider = object : LLMProvider {
            var rounds = 0
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
                if (rounds++ == 0) ModelTurn(null, listOf(NativeToolCall(callId, "set_timer", args.toString())))
                else ModelTurn("The simulated turn ended.")
        }
        withContext(PhoneIntents.Owner(words)) {
            NativeToolOrchestrator(provider, emptyList(), emptyMap(), authorization, moduleRegistry = registry).run(words)
        }
    }

    private class TimerModule : AgentModule {
        override val id = "benchmark_timer"
        override val name = "Benchmark timer"
        override val description = "Simulates a device write"
        override val risk = ModuleRisk.LOW
        override val androidPermissions = emptyList<String>()
        val invocations = mutableListOf<Int>()
        override val tools = listOf(object : NativeTool {
            override val definition = ToolDefinition("set_timer", "Set a synthetic timer", JSONObject())
            override suspend fun execute(arguments: JSONObject): String {
                invocations += arguments.getInt("minutes")
                return """{"opened":true}"""
            }
        })
        override val toolPermissions = mapOf("set_timer" to ToolPermission.READ_ONLY)
        override fun start() = Unit
        override fun stop() = Unit
    }
}
