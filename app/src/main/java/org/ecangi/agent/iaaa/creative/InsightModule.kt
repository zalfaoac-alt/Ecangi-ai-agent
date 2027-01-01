package org.ecangi.agent.iaaa.creative

import android.content.Context
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.GeminiFallbackProvider
import org.ecangi.agent.iaaa.MemoryProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.SourceLedger
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.WebSearchNativeTool
import org.ecangi.agent.iaaa.cognitive.Lessons
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleRisk
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import java.io.File

/**
 * Insight Engine (phase 6) as a module. It reuses the app's own provider, web search, page reader, source ledger and
 * explicit memory; the central ActionGate classifies its tools, and Stop reaches every stage through ScreenPolicy.
 */
class InsightModule internal constructor(
    private val memory: () -> SovereignMemory,
    private val newEngine: () -> InsightEngine
) : AgentModule {
    constructor(context: Context) : this(
        { MemoryProvider.getOrInit { File(context.filesDir, "sovereign_memory.json") } }, { engineFor(context) })

    override val id = ID
    override val name = "Insight / Insight Engine"
    override val description = "Finds non-obvious options for an open goal and tests them against real sources."
    override val risk = ModuleRisk.LOW
    override val androidPermissions = emptyList<String>()

    /** Only referenced owner notes, never unrelated recent memory. Select locally and exclude secrets. */
    private suspend fun ownerContext(goal: String): OwnerContext = OwnerContext(
        (if (goal.isBlank()) emptyList() else memory().recallAll())
            .filter { Text.mentions(goal, it.key) || Text.mentions(goal, it.value) }
            .filterNot { SovereignMemory.holdsSecret(it) || it.key.startsWith(Lessons.PREFIX) || it.key.startsWith(MemoryFeedbackStore.PREFIX) }
            .sortedByDescending { it.timestamp }.take(40)
            .map { ContextFact("mem:${it.id}", "${it.key}: ${it.value}".take(400)) })

    override val tools: List<NativeTool> = listOf(
        CreativeInsightNativeTool({ newEngine() }, { g -> ownerContext(g) }),
        InsightFeedbackNativeTool(object : FeedbackStore {
            override suspend fun weight(mechanismKey: String, contextKey: String) = 0.0
            override suspend fun record(feedback: OwnerFeedback) = MemoryFeedbackStore(memory()).record(feedback)
        })
    )
    override val toolPermissions = tools.associate { it.definition.name to ToolPermission.READ_ONLY }
    override fun start() = Unit
    override fun stop() = Unit

    companion object { const val ID = "insight" }
}

private fun engineFor(context: Context): InsightEngine {
    val whole = ModelProviderFactory.create(context)
    val main = org.ecangi.agent.iaaa.provider.BudgetHandover.of(context,
        (whole as? GeminiFallbackProvider)?.primary ?: whole)
    val mainId = org.ecangi.agent.iaaa.spend.SpendMeter.account(ModelProviderFactory.primaryId(context))
    val search = WebSearchNativeTool.forApp(context)
    val read = ModelProviderFactory.createReadWebTool(SourceLedger(context.filesDir))
    val geminiKey = { GroqKeyStore(context, "gemini") }
    return InsightEngine(
        ModelInsightReasoner(main),
        listOf(
            LlmCandidateProvider(mainId, main, { main.answeredBy }) {
                mainId != "deepseek" ||
                    runCatching { GroqKeyStore(context, "deepseek").read().isNotBlank() }.getOrDefault(false)
            },
            GeminiCandidateProvider(
                { body -> org.ecangi.agent.cleanv2.GeminiVisionClient({ geminiKey().read() }).generate(body) },
                { runCatching { geminiKey().read().isNotBlank() }.getOrDefault(false) })
        ),
        ToolWebResearch(search, read),
        MemoryFeedbackStore(MemoryProvider.getOrInit { File(context.filesDir, "sovereign_memory.json") }),
        StopSignal { ScreenPolicy.stopped.get() }
    )
}
