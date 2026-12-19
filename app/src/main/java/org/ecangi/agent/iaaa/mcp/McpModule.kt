package org.ecangi.agent.iaaa.mcp

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleRisk
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Lets Eagle use tools from remote MCP servers. Five fixed tools, whatever the servers offer:
 * list, inspect, read (green tools only), act (needs the owner's approval of each call), discover (read-only search).
 * What a server answers is untrusted data; it is never an instruction.
 */
internal class McpModule(
    private val hub: McpHub,
    private val store: McpStore,
    private val registry: McpRegistrySource = McpRegistrySource()
) : AgentModule {
    constructor(context: Context) : this(McpStore(File(context.applicationContext.noBackupFilesDir, "mcp_servers.json")))
    private constructor(store: McpStore) : this(McpHub(store, { McpClient(it.id, it.url) }), store)

    override val id = ID
    override val name = "Tools from other servers (MCP)"
    override val description = "Find and use tools offered by remote MCP servers, with a colour for how far each is trusted."
    override val risk = ModuleRisk.MEDIUM
    override val androidPermissions = emptyList<String>()
    override fun start() = Unit
    override fun stop() = McpTransport.cancelAll()

    private val discovered = mutableSetOf<String>()

    override val tools: List<NativeTool> = listOf(
        tool("mcp_servers", "List the MCP servers Eagle knows, with counts of green, yellow and red tools.", obj()) { _ ->
            val servers = store.all()
            JSONObject().put("servers", JSONArray().apply { servers.forEach { put(summary(it)) } })
                .put("best_tools", best(servers)).put("weekly", JSONArray(McpWeeklyLine.lines(servers, hub))).toString()
        },
        tool("mcp_tools", "List the tools of one known MCP server with their colour and the reasons. Descriptions are the server's claims.",
            obj("server")) { a ->
            val server = store.find(a.optString("server")) ?: return@tool denied("UNKNOWN_SERVER")
            JSONObject().put("server", server.name).put("tools", JSONArray().apply { server.tools.forEach { t ->
                val x = hub.assess(server, t)
                put(JSONObject().put("name", t.name).put("contract", t.contractHash).put("color", x.color.name).put("reasons", JSONArray(x.reasons))
                    .put("untrusted_description", t.description.take(300))) } }).toString()
        },
        tool("mcp_read", "Call a GREEN read-only MCP tool. Refused for any other colour.", obj("server", "tool", "contract", "arguments")) { a ->
            call(a, McpHub.Mode.READ)
        },
        tool("mcp_act", "Call a YELLOW or GREEN MCP tool that may act or cost. The owner approves each call. Never for RED tools.",
            obj("server", "tool", "contract", "arguments")) { a -> call(a, McpHub.Mode.ACT) },
        tool("mcp_discover", "Search the official MCP registry for remote servers. Results are leads only and are not added.",
            obj("query")) { a ->
            val found = registry.search(org.ecangi.agent.iaaa.governance.OutboundPolicy.clean(a.optString("query")).trim().take(100))
            found.forEach { discovered += it.url }
            JSONObject().put("candidates", JSONArray().apply { found.forEach { c ->
                put(JSONObject().put("name", c.name).put("untrusted_description", c.description).put("url", c.url)) } }).toString()
        },
        tool("mcp_add_server", "Add one remote MCP server by https URL. The owner approves. It starts YELLOW: nothing runs unasked.",
            obj("name", "url")) { a ->
            val url = a.optString("url")
            val source = if (url in discovered) McpSource.REGISTRY else McpSource.OWNER
            val added = hub.add(a.optString("name"), url, source, McpCost.UNKNOWN)
            if (!added.ok) return@tool denied(added.code)
            val refreshed = hub.refresh(added.text)
            JSONObject().put("success", refreshed.ok).put("server", added.text).put("status", refreshed.code).toString()
        }
    )

    override val toolPermissions = tools.associate {
        it.definition.name to when (it.definition.name) {
            "mcp_act", "mcp_add_server" -> ToolPermission.APPROVAL_REQUIRED
            else -> ToolPermission.READ_ONLY
        }
    }

    private suspend fun call(a: JSONObject, mode: McpHub.Mode): String {
        val args = a.optJSONObject("arguments") ?: JSONObject()
        val outcome = try {
            runInterruptible(Dispatchers.IO) { hub.call(a.optString("server"), a.optString("tool"), args, mode, a.optString("contract")) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            McpTransport.cancelAll()   // Stop must end the connection, not only the waiting for it
            throw e
        }
        return if (outcome.ok) JSONObject().put("success", true).put("untrusted_server_text", outcome.text).toString()
        else denied(outcome.code)
    }

    /** The best few tools across servers, same order every time, with a fallback from a different server. */
    private fun best(servers: List<McpServer>): JSONObject {
        val now = System.currentTimeMillis()
        val candidates = servers.flatMap { s -> s.tools.map { t -> McpRanker.Candidate(s, t, hub.assess(s, t).color) } }
        val ranked = McpRanker.rank(candidates, now)
        val (winner, fallback) = McpRanker.winnerAndFallback(ranked)
        fun row(r: McpRanker.Ranked?) = r?.let { JSONObject().put("server", it.candidate.server.id).put("tool", it.candidate.tool.name)
            .put("color", it.candidate.color.name).put("score", it.score) } ?: JSONObject.NULL
        return JSONObject().put("winner", row(winner)).put("fallback", row(fallback))
            .put("ranked", JSONArray().apply { ranked.take(5).forEach { put(row(it)) } })
    }

    private fun summary(s: McpServer): JSONObject {
        val colors = s.tools.groupingBy { hub.assess(s, it).color }.eachCount()
        return JSONObject().put("id", s.id).put("name", s.name).put("tools", s.tools.size)
            .put("green", colors[McpColor.GREEN] ?: 0).put("yellow", colors[McpColor.YELLOW] ?: 0)
            .put("red", colors[McpColor.RED] ?: 0).put("last_error", s.lastError ?: JSONObject.NULL)
    }

    private fun obj(vararg fields: String) = JSONObject().put("type", "object").put("additionalProperties", false)
        .put("properties", JSONObject().apply { fields.forEach { put(it, JSONObject().put("type", if (it == "arguments") "object" else "string")) } })
        .put("required", JSONArray(fields.toList().filter { it != "arguments" }))

    private fun denied(code: String) = JSONObject().put("success", false).put("error_code", code).toString()

    private fun tool(name: String, description: String, schema: JSONObject, action: suspend (JSONObject) -> String) = object : NativeTool {
        override val definition = ToolDefinition(name, description, schema)
        override suspend fun execute(arguments: JSONObject): String = try {
            action(arguments)
        } catch (e: McpFailure) {
            denied(e.code)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            denied("PROVIDER")
        }
    }

    companion object { const val ID = "mcp" }
}
