package org.ecangi.agent.iaaa.selfcheck

import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray

/** S1 fixture entry point. It cannot enter ChatTurn, install normal modules or select a network provider. */
internal class AuditExecutor private constructor(
    private val purpose: SelfCheckBoundary.Session,
    private val script: List<ModelTurn>,
    private val tools: List<NativeTool>,
    private val permissions: Map<String, ToolPermission>
) {
    internal suspend fun runFixture(prompt: String): AgentAnswer = withContext(purpose) { runBound(prompt) }

    /** If a future adapter hops to a scope that lost the tag, it cannot run even the fixture model. */
    internal suspend fun runBound(prompt: String): AgentAnswer {
        requirePurpose()
        var next = 0
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                requirePurpose()
                return script.getOrNull(next++) ?: throw ProviderFailure.Unavailable("Audit fixture model is exhausted.")
            }
        }
        return NativeToolOrchestrator(provider, tools, permissions, allowModules = false, boundAuditId = purpose.auditId)
            .run(prompt)
    }

    private suspend fun requirePurpose() {
        if (coroutineContext[SelfCheckBoundary.Key] !== purpose)
            throw ProviderFailure.Unavailable(SelfCheckBoundary.BLOCKED)
        if (ScreenPolicy.stopped.get()) throw ProviderFailure.Unavailable("STOPPED_BY_OWNER")
    }

    companion object {
        fun fixture(script: List<ModelTurn>, tools: List<NativeTool>, permissions: Map<String, ToolPermission>): AuditExecutor =
            AuditExecutor(SelfCheckBoundary.Session(), script.toList(), tools.toList(), permissions.toMap())
    }
}
