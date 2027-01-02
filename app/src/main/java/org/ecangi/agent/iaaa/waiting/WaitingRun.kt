package org.ecangi.agent.iaaa.waiting

import android.content.Context
import java.util.UUID
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.AuthorizedNativeDispatch
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.RunPolicy
import org.ecangi.agent.iaaa.ToolAuthorization
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.actions.ActionTrail
import org.ecangi.agent.iaaa.composio.ComposioRun
import org.ecangi.agent.iaaa.execution.ExecutionTools
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.screen.ScreenRun
import org.ecangi.agent.iaaa.tools.ForgetNativeTool
import org.ecangi.agent.iaaa.tools.RememberNativeTool

/**
 * He pressed yes on an act that waited for him. It runs now, in his presence, through the same gate as any act of a
 * chat; a tool that has a card of its own (an account to choose, a message to send) still shows it.
 */
internal class WaitingRun(private val waiting: WaitingActions, private val tools: () -> Map<String, Pair<NativeTool,
    ToolPermission>>,
                          private val authorization: ToolAuthorization, private val stopped: () -> Boolean) {
    /** null = it was not there any more. An act that never started waits again. */
    suspend fun run(id: String): ToolExecutionRecord? {
        if (stopped()) return ToolExecutionRecord(id, "", false, "STOPPED_BY_OWNER")
        val item = waiting.take(id) ?: return null
        var started = false
        try {
            val ready = tools()
            val call = NativeToolCall(UUID.randomUUID().toString(), item.tool, item.arguments)
            val permission: (String) -> ToolPermission = { ready[it]?.second ?: ToolPermission.FORBIDDEN }
            return withContext(PhoneIntents.Owner(item.said) + ComposioRun(authorization) + ScreenRun()) {
                ActionTrail.follow(call, permission(item.tool)) {
                    kotlin.coroutines.coroutineContext[ActionTrail]?.approved()
                    AuthorizedNativeDispatch({ ready.mapValues { it.value.first } }, permission,
                        if (item.tool == "forget") authorization else HisYes(authorization), null)
                        .execute(call, RunPolicy(item.said), null) { started = true }
                }
            }
        } finally { if (!started) waiting.putBack(item) }
    }

    /** The list showed him every word of this call and he pressed yes: it is not asked again. What is to be forgotten
     *  is looked up first, so that one is. */
    private class HisYes(cards: ToolAuthorization) : ToolAuthorization by cards {
        override suspend fun approved(call: NativeToolCall, arguments: org.json.JSONObject) = true
        override suspend fun refusalCode(call: NativeToolCall, arguments: org.json.JSONObject): String? = null
    }

    companion object {
        fun forApp(context: Context, memory: org.ecangi.agent.iaaa.SovereignMemory, authorization: ToolAuthorization) =
            WaitingRun(WaitingActions.of(context), {
            val core = ExecutionTools.builtIn(context) + RememberNativeTool(memory) + ForgetNativeTool(memory) +
                org.ecangi.agent.iaaa.cognitive.Lessons.Tool(memory)
            core.associate { it.definition.name to (it to ToolPermission.APPROVAL_REQUIRED) } +
                ModuleRegistry.forApp(context).enabledTools().associate {
                    it.tool.definition.name to (it.tool to it.permission) }
        }, authorization) { org.ecangi.agent.iaaa.screen.ScreenPolicy.stopped.get() }
    }
}
