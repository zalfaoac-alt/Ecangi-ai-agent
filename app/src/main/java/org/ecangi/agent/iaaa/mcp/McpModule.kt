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
    constructor(context: Context) : this(McpStore.at(File(context.applicationContext.noBackupFilesDir,
        "mcp_servers.json")))
    private constructor(store: McpStore) : this(McpHub(store, { McpClient(it.id, it.url) }), store)

    override val id = ID
    override val name = "Tools from other servers (MCP)"
    override val description =
        "Find and use tools offered by remote MCP servers, with a colour for how far each is trusted."
    override val risk = ModuleRisk.MEDIUM
    override val androidPermissions = emptyList<String>()
    override fun start() = Unit
    override fun stop() = McpTransport.cancelAll()

    init {
        McpCardFacts.lookup = { serverId, tool ->
            store.find(serverId)?.let { s -> s.tools.firstOrNull { it.name == tool }?.let { t ->
                val x = hub.assess(s, t)
                McpCardFacts.Facts(s.name, s.url, McpCardFacts.origin(s.source),
                    McpCardFacts.verdict(x.reasons, s.cost), McpCardFacts.claims(t.readOnlyHint)) } }
        }
    }

    private val views = McpViews(hub)
    private val discovered: MutableSet<String> = java.util.Collections.synchronizedSet(mutableSetOf())

    override val tools: List<NativeTool> = listOf(
        tool("mcp_servers", "List the MCP servers Eagle knows, with counts of green, yellow and red tools.", obj()) {
            _ ->
            val servers = store.all()
            JSONObject().put("servers", JSONArray().apply { servers.forEach { put(views.summary(it)) } })
                .put("best_tools", views.best(servers)).put("weekly", JSONArray(McpWeeklyLine.lines(servers, hub)))
                    .toString()
        },
        tool("mcp_tools",
            "List the tools of one known MCP server a page at a time, or with `tool` give that tool's exact " +
            "input schema. Descriptions are the server's claims.", toolsSchema()) { a ->
            val server = store.find(a.optString("server")) ?: return@tool McpResults.denied("UNKNOWN_SERVER")
            val wanted = a.optString("tool")
            if (wanted.isNotEmpty()) views.inspect(server, wanted) else views.listPage(server, a.optInt("offset",
                0).coerceAtLeast(0))
        },
        tool("mcp_read", "Call a GREEN read-only MCP tool. Refused for any other colour.",
            obj("server", "tool", "contract", "arguments")) { a ->
            call(a, McpHub.Mode.READ)
        },
        tool("mcp_act", "Call a YELLOW or GREEN MCP tool that may act, pay, delete or cost. The owner approves each " +
            "exact call. Never for RED tools.",
            obj("server", "tool", "contract", "arguments")) { a -> call(a, McpHub.Mode.ACT) },
        tool("mcp_discover", "Search the official MCP registry for remote servers. Results are leads only and are " +
            "not added.",
            obj("query")) { a ->
            val query = org.ecangi.agent.iaaa.governance.OutboundPolicy.clean(a.optString("query")).trim().take(
                QUERY_CHARS)
            val page = stoppable { registry.search(query) }
            val found = page.candidates
            found.forEach { c ->
                runCatching { McpTransport.canonicalUrl(c.url) }.getOrNull()?.let { discovered += it } }
            JSONObject().put("complete", !page.more).put("pages_read", 1)
                .put("candidates", JSONArray().apply { found.forEach { c ->
                put(JSONObject().put("name", c.name).put("untrusted_description", c.description).put("url", c.url)) } })
                    .toString()
        },
        tool("mcp_add_server", "Add one remote MCP server by https URL. The owner approves. It starts YELLOW: " +
            "nothing runs unasked.",
            obj("name", "url")) { a ->
            val url = a.optString("url")
            val added = hub.add(a.optString("name"), url, originOf(url), McpCost.UNKNOWN)
            if (!added.ok) return@tool McpResults.denied(added.code)
            val refreshed = stoppable { hub.refresh(added.text) }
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
        val args = when {
            raw == null || raw == JSONObject.NULL -> JSONObject()
            raw is JSONObject -> raw
            else -> return McpResults.named(McpResults.denied("INVALID_ARGUMENTS", "NOT_SENT_OR_REFUSED"), a)
        }
        val outcome = stoppable { hub.call(a.optString("server"), a.optString("tool"), args, mode,
            a.optString("contract")) }
        return McpResults.render(outcome, a, mode)
    }

    /** Every wait for a server: Stop must end the connection, not only the waiting for it. */
    private suspend fun <T> stoppable(work: () -> T): T = try {
        runInterruptible(Dispatchers.IO) { work() }
    } catch (e: kotlinx.coroutines.CancellationException) {
        McpTransport.cancelAll()
        throw e
    }

    /** Where the address came from: the owner's own words, the registry listing, or only the model. */
    private suspend fun originOf(url: String): McpSource {
        val canonical = runCatching { McpTransport.canonicalUrl(url) }.getOrNull() ?: return McpSource.MODEL
        val owner = kotlin.coroutines.coroutineContext[org.ecangi.agent.iaaa.phone.PhoneIntents.Owner]
        val written = owner?.let { it.text + " " + it.earlier }.orEmpty()
        val typed = URL.findAll(written).any { runCatching { McpTransport.canonicalUrl(it.value.trimEnd('.', ',', ';',
            ')')) }.getOrNull() == canonical }
        return when { typed -> McpSource.OWNER; canonical in discovered -> McpSource.REGISTRY; else -> McpSource.MODEL }
    }

    private fun toolsSchema() = JSONObject().put("type", "object").put("additionalProperties", false)
        .put("properties", JSONObject().put("server", JSONObject().put("type", "string"))
            .put("tool", JSONObject().put("type", "string").put("description",
                "Name of one tool: returns its exact input schema."))
            .put("offset", JSONObject().put("type", "integer").put("minimum", 0)))
        .put("required", JSONArray().put("server"))

    private fun obj(vararg fields: String) = JSONObject().put("type", "object").put("additionalProperties", false)
        .put("properties", JSONObject().apply {
            fields.forEach { put(it, JSONObject().put("type", if (it == "arguments") "object" else "string")) } })
        .put("required", JSONArray(fields.toList().filter { it != "arguments" }))


    private fun tool(name: String, description: String, schema: JSONObject, action: suspend (JSONObject) -> String) =
        object : NativeTool {
        override val definition = ToolDefinition(name, description, schema)
        override suspend fun execute(arguments: JSONObject): String = try {
            action(arguments)
        } catch (e: McpFailure) {
            McpResults.denied(e.code)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            McpResults.denied("PROVIDER")
        }
    }

    companion object {
        const val ID = "mcp"
        private const val QUERY_CHARS = 80
        private val URL = Regex("https://[^\\s\"'<>]+")
    }
}
