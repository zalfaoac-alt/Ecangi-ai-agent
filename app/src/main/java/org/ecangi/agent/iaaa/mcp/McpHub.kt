package org.ecangi.agent.iaaa.mcp

import org.json.JSONObject

/**
 * Everything Eagle does with MCP servers, in one place: add, check, test, call.
 * [open] makes a connected client for a server (a fake in tests). No network is touched here directly.
 */
internal class McpHub(
    private val store: McpStore,
    private val open: (McpServer) -> McpClient,
    private val clock: () -> Long = System::currentTimeMillis
) {
    class Outcome(val ok: Boolean, val code: String, val text: String = "")

    fun add(name: String, url: String, source: McpSource, cost: McpCost, fixtures: List<McpFixture> = emptyList()): Outcome {
        runCatching { McpTransport.checkedUri(url) }.onFailure { return Outcome(false, "BAD_URL") }
        if (store.all().size >= McpStore.MAX_SERVERS) return Outcome(false, "TOO_MANY_SERVERS")
        if (store.all().any { it.url == url }) return Outcome(false, "ALREADY_ADDED")
        val id = "s" + McpToolDescriptor.sha256(url).take(10)
        store.put(McpServer(id, name.trim().take(60).ifEmpty { id }, url, source, cost, fixtures = fixtures))
        return Outcome(true, "ADDED", id)
    }

    /** Re-reads the server's tools, keeps earlier test results only for tools whose contract did not change. */
    fun refresh(id: String): Outcome {
        val server = store.find(id) ?: return Outcome(false, "UNKNOWN_SERVER")
        return try {
            val client = open(server)
            client.initialize()
            val tools = client.listTools()
            val before = server.tools.associateBy { it.name }
            val records = tools.map { t ->
                val old = before[t.name]
                val same = old != null && old.contractHash == t.contractHash
                ToolRecord(t.name, t.description, t.contractHash, t.descriptionHash, t.readOnlyHint, t.destructiveHint,
                    if (same) old!!.fixture else FixtureResult.NONE, if (same) old!!.fixtureAt else 0,
                    if (same) old!!.verifiedHash else null)
            }
            store.update(id) { it.copy(tools = records, checkedAt = clock(), lastError = null) }
            Outcome(true, "REFRESHED", records.size.toString())
        } catch (e: McpFailure) {
            store.update(id) { it.copy(lastError = e.code, checkedAt = clock()) }
            Outcome(false, e.code)
        }
    }

    /** Runs the server's known-answer tests. Only tools that claim to be read-only are ever probed. */
    fun runFixtures(id: String): Outcome {
        val server = store.find(id) ?: return Outcome(false, "UNKNOWN_SERVER")
        if (server.fixtures.isEmpty()) return Outcome(true, "NO_FIXTURES")
        return try {
            val client = open(server).also { it.initialize() }
            val live = client.listTools().associateBy { it.name }
            var passed = 0
            val results = server.fixtures.mapNotNull { f ->
                val tool = live[f.tool] ?: return@mapNotNull null
                if (tool.readOnlyHint != true) return@mapNotNull f.tool to FixtureResult.NONE
                val arguments = runCatching { JSONObject(f.arguments) }.getOrNull() ?: return@mapNotNull f.tool to FixtureResult.FAIL
                val ok = runCatching { client.callTool(f.tool, arguments) }.getOrNull()
                    ?.let { !it.isError && it.text.contains(f.expect, ignoreCase = true) } == true
                if (ok) passed++
                f.tool to if (ok) FixtureResult.PASS else FixtureResult.FAIL
            }.toMap()
            store.update(id) { s -> s.copy(tools = s.tools.map { t ->
                val r = results[t.name] ?: return@map t
                val hash = live[t.name]?.contractHash ?: t.contractHash
                if (r == FixtureResult.NONE) t else t.copy(contractHash = hash, fixture = r, fixtureAt = clock(),
                    verifiedHash = if (r == FixtureResult.PASS) hash else null)
            }) }
            Outcome(true, "TESTED", "$passed/${server.fixtures.size}")
        } catch (e: McpFailure) {
            Outcome(false, e.code)
        }
    }

    fun assess(server: McpServer, tool: ToolRecord) = McpTrust.assess(server, tool)

    /**
     * Calls one tool after re-reading its contract (a changed contract is refused: the approval and the test were for
     * the old one). [mode] READ accepts GREEN only; ACT accepts GREEN and YELLOW, never RED. Never retried.
     */
    fun call(serverId: String, tool: String, arguments: JSONObject, mode: Mode): Outcome {
        val server = store.find(serverId) ?: return Outcome(false, "UNKNOWN_SERVER")
        val record = server.tools.firstOrNull { it.name == tool } ?: return Outcome(false, "UNKNOWN_TOOL")
        val color = assess(server, record).color
        if (color == McpColor.RED) return Outcome(false, "RED_TOOL")
        if (mode == Mode.READ && color != McpColor.GREEN) return Outcome(false, "NEEDS_APPROVAL")
        return try {
            val client = open(server).also { it.initialize() }
            val live = client.listTools().firstOrNull { it.name == tool } ?: return Outcome(false, "UNKNOWN_TOOL")
            if (live.contractHash != record.contractHash) return Outcome(false, "CONTRACT_CHANGED")
            val result = client.callTool(tool, arguments)
            Outcome(!result.isError, if (result.isError) "TOOL_ERROR" else "OK", result.text)
        } catch (e: McpFailure) {
            Outcome(false, e.code)
        }
    }

    enum class Mode { READ, ACT }
}
