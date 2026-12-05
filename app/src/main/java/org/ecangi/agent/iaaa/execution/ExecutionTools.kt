package org.ecangi.agent.iaaa.execution

import android.content.Context
import kotlinx.coroutines.withContext
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.ArithmeticNativeTool
import org.ecangi.agent.iaaa.RunPolicy
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ReadFileNativeTool
import org.ecangi.agent.iaaa.SaveToFileNativeTool
import org.ecangi.agent.iaaa.SourceLedger
import org.ecangi.agent.iaaa.WebSearchNativeTool
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.tools.ClockNativeTool
import org.ecangi.agent.iaaa.tools.ReadDocumentNativeTool
import org.json.JSONObject
import java.io.File

/**
 * The tools a task step may call, built the same way as in a chat turn. Module tools come already wrapped by
 * ActionGate (ModuleRegistry.enabledTools), and each step runs with the task's own owner words as context, so a
 * phone action still needs his words to have asked for it. With nobody watching, the run is marked Unattended:
 * the gate then lets it read only, whatever the plan says.
 */
object ExecutionTools {
    /** Pure: picks the tool by name; an unknown or disabled tool is a failure the task reports. */
    fun pick(tools: List<NativeTool>, name: String): NativeTool? = tools.firstOrNull { it.definition.name == name }

    fun available(context: Context): List<NativeTool> = listOf(
        ArithmeticNativeTool(),
        WebSearchNativeTool(tavilyKey = { GroqKeyStore(context, "tavily").read() }),
        ModelProviderFactory.createReadWebTool(SourceLedger(context.filesDir)),
        ReadFileNativeTool(context), SaveToFileNativeTool(context),
        ReadDocumentNativeTool(File(context.filesDir, "documents").also { it.mkdirs() }),
        ClockNativeTool(),
        org.ecangi.agent.iaaa.creative.CreativeInsightNativeTool(ModelProviderFactory.create(context),
            WebSearchNativeTool(tavilyKey = { GroqKeyStore(context, "tavily").read() }))
    ) + ModuleRegistry.forApp(context).enabledTools().map { it.tool }

    /** Names and descriptions, for the planner. */
    fun offered(context: Context): Map<String, String> = available(context).associate { it.definition.name to it.definition.description }

    /**
     * Corrective F-S01: a write inside a task (saving a file, remembering) needs the owner's own words for it, and no
     * untrusted source read before it in the same task. The same rule as in a chat turn (RunPolicy), not a looser one.
     */
    internal fun writeAllowed(tool: String, ownerText: String, executedTools: List<String>): Boolean {
        if (tool != "save_to_file" && tool != "remember") return true
        val policy = RunPolicy(ownerText)
        executedTools.forEach { policy.observe(it, ToolExecutionRecord("", it, true, "")) }
        return policy.autoApproves(tool)
    }

    fun executor(context: Context, task: ExecutionStore.Task, attended: Boolean): StepExecutor = { name, args: JSONObject ->
        if (name == ResearchStep.TOOL) true to ResearchStep.run(context, ResearchStep.prompt(task.steps.take(task.next), args.optString("instruction")))
        else {
            val tool = pick(available(context), name)
            val before = task.steps.take(task.next).filter { it.state == ExecutionStore.StepState.DONE || it.state == ExecutionStore.StepState.EXECUTED || it.state == ExecutionStore.StepState.PARTIAL }.map { it.tool }
            if (tool == null) false to "UNKNOWN_TOOL: $name is not available (module off?)"
            else if (!writeAllowed(name, task.ownerText, before)) false to ScreenPolicy.error("PERMISSION_DENIED",
                "The owner's own words did not ask for this write, or something untrusted was read before it.")
            else {
                val owner = PhoneIntents.Owner(task.ownerText)
                val ctx = if (attended) owner else owner + PhoneIntents.Unattended
                true to withContext(ctx) { tool.execute(args) }
            }
        }
    }
}
