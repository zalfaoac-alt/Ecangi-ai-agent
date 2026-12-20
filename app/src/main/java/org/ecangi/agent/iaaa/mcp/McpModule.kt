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
    constructor(context: Context) : this(McpStore.at(File(context.applicationContext.noBackupFilesDir, "mcp_servers.json")))
    private constructor(store: McpStore) : this(McpHub(store, { McpClient(it.id, it.url) }), store)

    override val id = ID
    override val name = "Tools from other servers (MCP)"
    override val description = "Find and use tools offered by remote MCP servers, with a colour for how far each is trusted."
    override val risk = ModuleRisk.MEDIUM
    override val androidPermissions = emptyList<String>()
    override fun start() = Unit
    override fun stop() = McpTransport.cancelAll()

    init {
        McpCardFacts.lookup = { serverId, tool ->
            store.find(serverId)?.let { s -> s.tools.firstOrNull { it.name == tool }?.let { t ->
                val x = hub.assess(s, t)
                McpCardFacts.Facts(s.name, s.url, x.color.name, x.reasons, s.cost.name, s.source.name,
                    t.readOnlyHint, t.destructiveHint, t.contractHash) } }
        }
    }

    private val discovered: MutableSet<String> = java.util.Collections.synchronizedSet(mutableSetOf())

    override val tools: List<NativeTool> = listOf(
        tool("mcp_servers", "List the MCP servers Eagle knows, with counts of green, yellow and red tools.", obj()) { _ ->
            val servers = store.all()
            JSONObject().put("servers", JSONArray().apply { servers.forEach { put(summary(it)) } })
                .put("best_tools", best(servers)).put("weekly", JSONArray(McpWeeklyLine.lines(servers, hub))).toString()
        },
        tool("mcp_tools", "List the tools of one known MCP server a page at a time, or with `tool` give that tool's exact " +
            "input schema. Descriptions are the server's claims.", toolsSchema()) { a ->
            val server = store.find(a.optString("server")) ?: return@tool denied("UNKNOWN_SERVER")
            val wanted = a.optString("tool")
            if (wanted.isNotEmpty()) inspect(server, wanted) else listPage(server, a.optInt("offset", 0).coerceAtLeast(0))
        },
        tool("mcp_read", "Call a GREEN read-only MCP tool. Refused for any other colour.", obj("server", "tool", "contract", "arguments")) { a ->
            call(a, McpHub.Mode.READ)
        },
        tool("mcp_act", "Call a YELLOW or GREEN MCP tool that may act or cost. The owner approves each call. Never for RED tools.",
            obj("server", "tool", "contract", "arguments")) { a -> call(a, McpHub.Mode.ACT) },
        tool("mcp_discover", "Search the official MCP registry for remote servers. Results are leads only and are not added.",
            obj("query")) { a ->
            val found = registry.search(org.ecangi.agent.iaaa.governance.OutboundPolicy.clean(a.optString("query")).trim().take(80))
            found.forEach { c -> runCatching { McpTransport.canonicalUrl(c.url) }.getOrNull()?.let { discovered += it } }
            JSONObject().put("candidates", JSONArray().apply { found.forEach { c ->
                put(JSONObject().put("name", c.name).put("untrusted_description", c.description).put("url", c.url)) } }).toString()
        },
        tool("mcp_add_server", "Add one remote MCP server by https URL. The owner approves. It starts YELLOW: nothing runs unasked.",
            obj("name", "url")) { a ->
            val url = a.optString("url")
            val added = hub.add(a.optString("name"), url, originOf(url), McpCost.UNKNOWN)
            if (!added.ok) return@tool denied(added.code)
            val refreshed = hub.refresh(added.text)
            // Saved is not the same as checked: a failed check leaves the server in the list, and says so.
            JSONObject().put("success", refreshed.ok).put("saved", true).put("checked", refreshed.ok)
                .put("server", added.text).put("status", refreshed.code).toString()
        }
    )

    override val toolPermissions = tools.associate {
        it.definition.name to when (it.definition.name) {
            "mcp_act", "mcp_add_server" -> ToolPermission.APPROVAL_REQUIRED
            else -> ToolPermission.READ_ONLY
        }
    }

    private suspend fun call(a: JSONObject, mode: McpHub.Mode): String {
        // Arguments must be a JSON object when given; a wrong type is refused, never replaced by an empty object.
        val raw = a.opt("arguments")
        if (raw != null && raw != JSONObject.NULL && raw !is JSONObject) return named(denied("INVALID_ARGUMENTS", "NOT_SENT_OR_REFUSED"), a)
        val args = raw as? JSONObject ?: JSONObject()
        val outcome = try {
            runInterruptible(Dispatchers.IO) { hub.call(a.optString("server"), a.optString("tool"), args, mode, a.optString("contract")) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            McpTransport.cancelAll()   // Stop must end the connection, not only the waiting for it
            throw e
        }
        if (!outcome.ok && outcome.code != "TOOL_ERROR") return named(denied(outcome.code, nativeStatus(outcome.code)), a)
        val cut = McpTextCut.cut(outcome.text)
        return named(JSONObject().put("success", outcome.ok).put("native_status", nativeStatus(outcome.code))
            .put("untrusted_server_text", cut.text).put("truncated", outcome.truncated || cut.truncated)
            .put("full_length", maxOf(outcome.fullLength, outcome.text.length))
            .put("unsupported_content", outcome.unsupported)
            .put("effect_verified_by_eagle", false).toString(), a)
    }

    /** Adds which server and tool this result belongs to, so the owner's receipt can name them. */
    private fun named(json: String, a: JSONObject): String = JSONObject(json)
        .put("server", a.optString("server").take(40)).put("tool", a.optString("tool").take(64)).toString()

    /** What Eagle itself knows about a call, never what the server or the model says. */
    private fun nativeStatus(code: String) = when {
        code == "OK" -> "SENT_REPLY_RECEIVED_EFFECT_UNVERIFIED"
        code == "TOOL_ERROR" -> "SERVER_REPORTED_ERROR"
        code.startsWith("OUTCOME_UNKNOWN") -> "OUTCOME_UNKNOWN"
        else -> "NOT_SENT_OR_REFUSED"
    }

    /** Where the address came from, whatever the owner later approves: his own words, the registry listing, or only the model. */
    private suspend fun originOf(url: String): McpSource {
        val canonical = runCatching { McpTransport.canonicalUrl(url) }.getOrNull() ?: return McpSource.MODEL
        val owner = kotlin.coroutines.coroutineContext[org.ecangi.agent.iaaa.phone.PhoneIntents.Owner]
        val written = owner?.let { it.text + " " + it.earlier }.orEmpty()
        val typed = URL.findAll(written).any { runCatching { McpTransport.canonicalUrl(it.value.trimEnd('.', ',', ';', ')')) }.getOrNull() == canonical }
        return when { typed -> McpSource.OWNER; canonical in discovered -> McpSource.REGISTRY; else -> McpSource.MODEL }
    }

    private fun toolsSchema() = JSONObject().put("type", "object").put("additionalProperties", false)
        .put("properties", JSONObject().put("server", JSONObject().put("type", "string"))
            .put("tool", JSONObject().put("type", "string").put("description", "Name of one tool: returns its exact input schema."))
            .put("offset", JSONObject().put("type", "integer").put("minimum", 0)))
        .put("required", JSONArray().put("server"))

    /** One tool with its exact stored schema; the schema is bounded when stored, so this JSON is always valid and small. */
    private fun inspect(server: McpServer, name: String): String {
        val t = server.tools.firstOrNull { it.name == name } ?: return denied("UNKNOWN_TOOL")
        val verdict = hub.assess(server, t)
        return JSONObject().put("server", server.name).put("tool", JSONObject().put("name", t.name).put("contract", t.contractHash)
            .put("color", verdict.color.name).put("reasons", JSONArray(verdict.reasons))
            .put("read_only_claim", t.readOnlyHint ?: JSONObject.NULL).put("destructive_claim", t.destructiveHint ?: JSONObject.NULL)
            .put("schema_status", if (t.schema != null) "AVAILABLE" else "UNAVAILABLE_TOO_LARGE_OR_UNKNOWN_SHAPE")
            .put("input_schema", t.schema?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject.NULL)
            .put("untrusted_description", t.description.take(600))).toString()
    }

    /** A page of names that always fits the output limit, with the total and where the next page starts. */
    private fun listPage(server: McpServer, offset: Int): String {
        val rows = JSONArray()
        var next = offset
        while (next < server.tools.size) {
            val t = server.tools[next]
            val verdict = hub.assess(server, t)
            val row = JSONObject().put("name", t.name).put("contract", t.contractHash).put("color", verdict.color.name)
                .put("reasons", JSONArray(verdict.reasons.take(3)))
            if (rows.length() > 0 && (rows.toString().length + row.toString().length) > PAGE_CHARS) break
            rows.put(row); next++
        }
        return JSONObject().put("server", server.name).put("total", server.tools.size).put("offset", offset)
            .put("returned", rows.length()).put("next_offset", if (next < server.tools.size) next else JSONObject.NULL)
            .put("complete", next >= server.tools.size).put("tools", rows).toString()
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

    private fun denied(code: String, status: String? = null) = JSONObject().put("success", false).put("error_code", code)
        .apply { status?.let { put("native_status", it) } }.toString()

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

    companion object {
        const val ID = "mcp"
        private const val PAGE_CHARS = 5_500
        private val URL = Regex("https://[^\\s\"'<>]+")
    }
}
