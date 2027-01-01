package org.ecangi.agent.iaaa.orchestra

import android.content.Context
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.composio.ComposioKey
import org.ecangi.agent.iaaa.composio.ComposioRun
import org.ecangi.agent.iaaa.mcp.McpStore
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.modules.ModuleRisk
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.coroutines.coroutineContext

/**
 * Finds the right tool for each step of a task among everything Eagle can reach, and keeps the order between the steps.
 * It only finds and proposes. Running a tool stays with that tool: composio_execute, mcp_read, mcp_act and the phone's
 * own tools keep every check, budget and approval they have.
 */
internal class OrchestraModule(ports: ScoutPorts, private val experience: ToolExperience) : AgentModule {
    constructor(context: Context, registry: ModuleRegistry) : this(
        LivePorts(ComposioKey(context),
            McpStore.at(File(context.applicationContext.noBackupFilesDir, "mcp_servers.json")), registry),
        ToolExperience(File(context.applicationContext.noBackupFilesDir, ToolExperience.FILE)))

    override val id = ID
    override val name = "اختيار الأدوات / Tool orchestration"
    override val description = "Finds the best tool for each step of a task, in your apps and in outside tool servers."
    override val risk = ModuleRisk.LOW
    override val androidPermissions = emptyList<String>()

    private val scout = ToolScout(ports, ToolPicker(experience))
    private val views = OrchestraViews(experience)
    private val lock = Any()
    private var stopped = false
    private val running = HashSet<Job>()

    override fun start() = synchronized(lock) { stopped = false; active = experience }

    /** Ends any search in flight, refuses new ones and stops learning; one lock leaves no gap between the three. */
    override fun stop() = synchronized(lock) { stopped = true; active = null; running.toList().forEach { it.cancel() } }

    override val tools: List<NativeTool> = listOf(
        tool(FIND, FIND_TEXT, findSchema(), ::find),
        tool(DETAILS, "Exact input of one option of the last tool_find, by its ref (for example 2.1). Sends nothing.",
            schema(JSONObject().put("ref", text(REF_CHARS)), "ref"), ::details)
    )

    override val toolPermissions = tools.associate { it.definition.name to ToolPermission.READ_ONLY }

    private suspend fun find(arguments: JSONObject): String {
        val request = ToolRequest.parse(arguments) ?: return refused("INVALID_ARGUMENTS")
        val turn = coroutineContext[OrchestraTurn]
        val apps = coroutineContext[ComposioRun]
        return coroutineScope {
            val own = coroutineContext[Job]
            val admitted = synchronized(lock) { !stopped && own != null && running.add(own) }
            if (!admitted) return@coroutineScope refused("MODULE_STOPPED")
            try {
                val found = scout.look(request)
                val options = found.picks.flatten().map { it.option }
                apps?.discovered(options.filter { !it.readableByModel }.map { it.title })
                options.forEach { apps?.foundText(it.outsideText()) }
                turn?.plan?.remember(request.steps.map { it.need }, found.picks)
                views.result(request, found)
            } finally {
                synchronized(lock) { running.remove(own) }
            }
        }
    }

    private suspend fun details(arguments: JSONObject): String {
        val ref = (arguments.opt("ref") as? String)?.takeIf { arguments.length() == 1 }.orEmpty()
        val option = coroutineContext[OrchestraTurn]?.plan?.option(ref)
        return if (option == null) refused("UNKNOWN_REF") else views.details(ref, option)
    }

    private fun refused(code: String) = JSONObject().put("success", false).put("error_code", code).toString()

    private fun tool(name: String, about: String, input: JSONObject, run: suspend (JSONObject) -> String) =
        object : NativeTool {
            override val definition = ToolDefinition(name, about, input)
            override suspend fun execute(arguments: JSONObject): String = run(arguments)
        }

    private fun text(max: Int) = JSONObject().put("type", "string").put("maxLength", max)

    private fun schema(fields: JSONObject, vararg required: String) = JSONObject().put("type", "object")
        .put("properties", fields).put("required", JSONArray(required.toList())).put("additionalProperties", false)

    private fun findSchema(): JSONObject {
        val step = schema(JSONObject().put("need", text(ToolRequest.MAX_NEED)).put("topic", text(TOPIC_CHARS))
            .put("after", JSONObject().put("type", "array").put("items", JSONObject().put("type", "integer"))), "need")
        return schema(JSONObject().put("steps", JSONObject().put("type", "array").put("minItems", 1)
            .put("maxItems", ToolRequest.MAX_STEPS).put("items", step))
            .put("on_phone_only", JSONObject().put("type", "boolean")), "steps")
    }

    companion object {
        const val ID = "orchestra"
        const val FIND = "tool_find"
        const val DETAILS = "tool_details"
        private const val TOPIC_CHARS = 40
        private const val REF_CHARS = 5
        private const val FIND_TEXT = "Find the right tools when none of your own tools clearly does the job, or a " +
            "task needs several tools. Searches Eagle's own tools, his connected apps, known tool servers and, if " +
            "needed, the public registry. Give the steps of the task in order, five to a call, and call again for the " +
            "rest: need = a short English description that starts with the verb, topic = one English word for the app or " +
            "subject, after = numbers of earlier steps whose result it needs. Never put his private details in it. on_phone_only " +
            "sends nothing out. Then call the proposed tools. If one fails, use the next_option in its result, if any."

        @Volatile private var active: ToolExperience? = null

        /** The track record while this module is on; null while it is off, and then nothing is recorded. */
        fun learning(): ToolExperience? = active
    }
}
