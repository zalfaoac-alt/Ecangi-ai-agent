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

    fun add(
        name: String, url: String, source: McpSource, cost: McpCost,
        fixtures: List<McpFixture> = emptyList()
    ): Outcome {
        val canonical = runCatching { McpTransport.canonicalUrl(url) }.getOrElse { return Outcome(false, "BAD_URL") }
        if (store.all().size >= McpStore.MAX_SERVERS) return Outcome(false, "TOO_MANY_SERVERS")
        val known = store.all().any { runCatching { McpTransport.canonicalUrl(it.url) }.getOrNull() == canonical }
        if (known) return Outcome(false, "ALREADY_ADDED")
        val id = "s" + McpToolDescriptor.sha256(canonical).take(10)
        store.put(McpServer(id, name.trim().take(60).ifEmpty { id }, canonical, source, cost, fixtures = fixtures))
        return Outcome(true, "ADDED", id)
    }

    /** The owner states what the server costs; nothing else may. */
    fun setCost(id: String, cost: McpCost): Outcome =
        if (store.update(id) { it.copy(cost = cost) } == null) Outcome(false, "UNKNOWN_SERVER") else Outcome(true, "OK")

    /** Re-reads the server's tools, keeps earlier test results only for tools whose contract did not change. */
    fun refresh(id: String): Outcome {
        if (store.find(id) == null) return Outcome(false, "UNKNOWN_SERVER")
        return try {
            val client = open(store.find(id) ?: return Outcome(false, "UNKNOWN_SERVER"))
            client.initialize()
            val tools = client.listTools()
            var count = 0
            // The old records are read inside the update, so a test finished meanwhile is not lost.
            store.update(id) { current ->
                val before = current.tools.associateBy { it.name }
                val records = tools.map { t ->
                    val old = before[t.name]
                    val same = old != null && old.contractHash == t.contractHash
                    ToolRecord(t.name, t.description, t.contractHash, t.descriptionHash,
                        t.readOnlyHint, t.destructiveHint,
                        if (same) old!!.fixture else FixtureResult.NONE, if (same) old!!.fixtureAt else 0,
                        if (same) old!!.verifiedHash else null, t.inputNames)
                }
                count = records.size
                current.copy(tools = records, checkedAt = clock(), lastError = null)
            }
            Outcome(true, "REFRESHED", count.toString())
        } catch (e: McpFailure) {
            store.update(id) { it.copy(lastError = e.code, checkedAt = clock()) }
            Outcome(false, e.code)
        }
    }

    /**
     * The owner's known-answer test for a read-only tool. The expected text must be something the answer can only
     * contain if the tool really worked: not in the question, not in the tool's own name or description.
     */
    fun addFixture(id: String, tool: String, arguments: String, expect: String): Outcome {
        val server = store.find(id) ?: return Outcome(false, "UNKNOWN_SERVER")
        val record = server.tools.firstOrNull { it.name == tool } ?: return Outcome(false, "UNKNOWN_TOOL")
        if (record.readOnlyHint != true) return Outcome(false, "NOT_READ_ONLY")
        val args = runCatching { JSONObject(arguments) }.getOrNull() ?: return Outcome(false, "FIXTURE_INVALID")
        val wanted = expect.trim()
        val echoed = listOf(args.toString(), record.name, record.description)
            .any { it.contains(wanted, ignoreCase = true) }
        val badSize = wanted.length !in MIN_EXPECT..MAX_EXPECT || server.fixtures.size >= MAX_FIXTURES
        if (badSize || echoed) return Outcome(false, "FIXTURE_INVALID")
        store.update(id) {
            it.copy(fixtures = it.fixtures.filter { f -> f.tool != tool } + McpFixture(tool, args.toString(), wanted))
        }
        return Outcome(true, "FIXTURE_ADDED")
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
                val skipped = f.tool to FixtureResult.NONE
                val record = server.tools.firstOrNull { it.name == f.tool } ?: return@mapNotNull skipped
                val arguments = runCatching { JSONObject(f.arguments) }.getOrNull()
                    ?: return@mapNotNull f.tool to FixtureResult.FAIL
                // The same boundaries as a normal call: a tool that is RED, not read-only, declared destructive,
                // changed since it was recorded, or fed money-looking input is never probed.
                if (!probeAllowed(server, record, tool.contractHash, arguments)) return@mapNotNull skipped
                val reply = runCatching { client.callTool(f.tool, arguments) }.getOrNull()
                // Case-sensitive, and an empty or echoed expectation can never pass.
                val ok = reply != null && !reply.isError && f.expect.length >= MIN_EXPECT &&
                    reply.text.contains(f.expect)
                if (ok) passed++
                f.tool to if (ok) FixtureResult.PASS else FixtureResult.FAIL
            }.toMap()
            store.update(id) { s -> s.copy(tools = s.tools.map { t ->
                val r = results[t.name] ?: return@map t
                val liveHash = live[t.name]?.contractHash
                // A test counts only for the exact contract just tested; if it moved meanwhile, nothing is recorded.
                if (r == FixtureResult.NONE || liveHash != t.contractHash) t
                else t.copy(fixture = r, fixtureAt = clock(),
                    verifiedHash = if (r == FixtureResult.PASS) liveHash else null)
            }) }
            Outcome(true, "TESTED", "$passed/${server.fixtures.size}")
        } catch (e: McpFailure) {
            Outcome(false, e.code)
        }
    }

    private fun probeAllowed(
        server: McpServer, record: ToolRecord, liveContract: String, arguments: JSONObject
    ): Boolean {
        val untested = record.copy(fixture = FixtureResult.NONE, verifiedHash = null)
        return record.readOnlyHint == true && record.destructiveHint != true && record.contractHash == liveContract &&
            McpTrust.assess(server, untested, clock()).color != McpColor.RED &&
            !McpFinancial.argumentsLookFinancial(arguments)
    }

    fun assess(server: McpServer, tool: ToolRecord) = McpTrust.assess(server, tool, clock())

    /** Lets the owner repeat a call whose outcome was unknown (he looked at the other end himself). */
    fun clearUnknown(id: String): Outcome =
        if (store.update(id) { it.copy(unknown = emptyList()) } == null) Outcome(false, "UNKNOWN_SERVER")
        else Outcome(true, "OK")

    /**
     * Calls one tool after re-reading its contract. [contract] is the hash the owner approved (it must still be the
     * recorded one and the live one: a changed tool is refused, because approval and test were for the old one).
     * [mode] READ accepts GREEN only; ACT accepts GREEN and YELLOW, never RED, and never financial-looking input.
     * Never retried; a call whose outcome is unknown is not repeated until the owner allows it.
     */
    fun call(serverId: String, tool: String, arguments: JSONObject, mode: Mode, contract: String): Outcome {
        val server = store.find(serverId) ?: return Outcome(false, "UNKNOWN_SERVER")
        val record = server.tools.firstOrNull { it.name == tool } ?: return Outcome(false, "UNKNOWN_TOOL")
        if (record.contractHash != contract) return Outcome(false, "CONTRACT_CHANGED")
        val color = assess(server, record).color
        if (color == McpColor.RED) return Outcome(false, "RED_TOOL")
        if (mode == Mode.READ && color != McpColor.GREEN) return Outcome(false, "NEEDS_APPROVAL")
        if (arguments.toString().length > MAX_ARGUMENTS) return Outcome(false, "ARGUMENTS_TOO_LARGE")
        if (record.readOnlyHint != true && McpFinancial.argumentsLookFinancial(arguments))
            return Outcome(false, "FINANCIAL_BLOCKED")
        val key = McpToolDescriptor.sha256(serverId + "|" + tool + "|" + McpToolDescriptor.canonical(arguments))
        val repeated = server.unknown.any {
            it.startsWith("$key:") && clock() - it.substringAfter(':').toLong() < UNKNOWN_WINDOW_MS
        }
        if (repeated)
            return Outcome(false, "OUTCOME_UNKNOWN_DO_NOT_REPEAT")
        return try {
            val client = open(server).also { it.initialize() }
            val live = client.listTools().firstOrNull { it.name == tool } ?: return Outcome(false, "UNKNOWN_TOOL")
            if (live.contractHash != contract) return Outcome(false, "CONTRACT_CHANGED")
            val result = client.callTool(tool, arguments)
            Outcome(!result.isError, if (result.isError) "TOOL_ERROR" else "OK", result.text)
        } catch (e: McpFailure) {
            if (e.code == "OUTCOME_UNKNOWN") store.update(serverId) { s ->
                val recent = s.unknown.filter { clock() - it.substringAfter(':').toLong() < UNKNOWN_WINDOW_MS }
                s.copy(unknown = (recent + "$key:${clock()}").takeLast(50))
            }
            Outcome(false, e.code)
        }
    }

    enum class Mode { READ, ACT }

    companion object {
        const val MIN_EXPECT = 4
        const val MAX_EXPECT = 200
        const val MAX_FIXTURES = 20
        const val MAX_ARGUMENTS = 20_000
        const val UNKNOWN_WINDOW_MS = 24L * 60 * 60 * 1000
    }
}
