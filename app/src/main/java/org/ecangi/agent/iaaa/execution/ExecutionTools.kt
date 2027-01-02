package org.ecangi.agent.iaaa.execution

import android.content.Context
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.FileScope
import org.ecangi.agent.iaaa.deepmemory.ChatProject
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.ArithmeticNativeTool
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ReadFileNativeTool
import org.ecangi.agent.iaaa.ReturnedToolResult
import org.ecangi.agent.iaaa.SaveToFileNativeTool
import org.ecangi.agent.iaaa.SourceLedger
import org.ecangi.agent.iaaa.WebSearchNativeTool
import org.ecangi.agent.iaaa.actions.ActionTrail
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.modules.WorkLease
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

    internal fun builtIn(context: Context): List<NativeTool> = listOf(
        ArithmeticNativeTool(),
        WebSearchNativeTool.forApp(context),
        ModelProviderFactory.createReadWebTool(SourceLedger(context.filesDir)),
        ReadFileNativeTool(context), SaveToFileNativeTool(context),
        ReadDocumentNativeTool(File(context.filesDir, "documents").also { it.mkdirs() },
            permitted = { FileScope.permits(context, it) }),
        ClockNativeTool()
    )

    fun available(context: Context): List<NativeTool> = builtIn(context) + ModuleRegistry.forApp(context).enabledTools()
        .map { it.tool }

    internal fun taskContext(task: ExecutionStore.Task, attended: Boolean): kotlin.coroutines.CoroutineContext {
        val owner = PhoneIntents.Owner(task.ownerText) + ChatProject(task.project)
        return if (attended) owner else owner + PhoneIntents.Unattended
    }

    /** Names and contracts (the arguments each one takes), for the planner. */
    fun offered(context: Context): Map<String, JSONObject> = available(context)
        .associate { it.definition.name to it.definition.parameters }

    fun executor(context: Context, task: ExecutionStore.Task, attended: Boolean): StepExecutor = {
        name, args: JSONObject ->
        val tool = pick(available(context), name)
        if (tool == null) false to "UNKNOWN_TOOL: $name is not available (module off?)"
        else {
            val ctx = taskContext(task, attended)
            val call = NativeToolCall(task.id, name, args.toString())
            true to withContext(ctx) {
                ActionTrail.follow(call, null, task = true) {
                    WorkLease.require()
                    ReturnedToolResult.record(call, tool.execute(args))
                }.output
            }
        }
    }
}
