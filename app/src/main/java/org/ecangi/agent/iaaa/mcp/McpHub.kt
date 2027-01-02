package org.ecangi.agent.iaaa.mcp

import org.json.JSONObject

/**
 * Everything Eagle does with MCP servers, in one place: add, check, test, call.
 * [open] makes a connected client for a server (a fake in tests). No network is touched here directly.
 */
internal class McpHub(
    private val store: McpStore,
    private val open: (McpServer) -> McpClient,
    private val clock: () -> Long = System::currentTimeMillis,
    private val beforeAdd: () -> Unit = {}
) {
    private val ledger = McpLedger(store, clock)
    private val refusal = McpRefusal(store) { server, tool -> assess(server, tool) }

    class Outcome(
        val ok: Boolean, val code: String, val text: String = "",
        val truncated: Boolean = false, val unsupported: Boolean = false, val fullLength: Int = text.length
    ) {
        /** The tool call itself may have crossed to the server (reading its lists does not count). */
        var sent: Boolean = false
            private set

        fun after(sent: Boolean): Outcome = also { it.sent = sent }
    }

    fun add(
        name: String, url: String, source: McpSource, cost: McpCost,
        fixtures: List<McpFixture> = emptyList()
    ): Outcome {
        val canonical = runCatching { McpTransport.canonicalUrl(url) }.getOrElse { return Outcome(false, "BAD_URL") }
        if (store.all().size >= McpStore.MAX_SERVERS) return Outcome(false, "TOO_MANY_SERVERS")
        val known = store.all().any { runCatching { McpTransport.canonicalUrl(it.url) }.getOrNull() == canonical }
        if (known) return Outcome(false, "ALREADY_ADDED")
        beforeAdd()
        val id = "s" + McpToolDescriptor.sha256(canonical).take(10)
        val result = store.register(McpServer(id, name.trim().take(60).ifEmpty { id }, canonical, source, cost,
            fixtures = fixtures))
        return Outcome(result == "ADDED", result, if (result == "ADDED") id else "")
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
            val updated = store.update(id) { current ->
                val before = current.tools.associateBy { it.name }
                val records = tools.map { t ->
                    val old = before[t.name]
                    val same = old != null && old.contractHash == t.contractHash
                    ToolRecord(t.name, t.description, t.contractHash, t.descriptionHash,
                        t.readOnlyHint, t.destructiveHint,
                        if (same) old!!.fixture else FixtureResult.NONE, if (same) old!!.fixtureAt else 0,
                        if (same) old!!.verifiedHash else null, t.inputNames, t.schemaText)
                }
                count = records.size
                current.copy(tools = records, checkedAt = clock(), lastError = null)
            }
            if (updated == null) Outcome(false, "UNKNOWN_SERVER") else Outcome(true, "REFRESHED", count.toString())
        } catch (e: McpFailure) {
            store.update(id) { it.copy(lastError = e.code, checkedAt = clock()) }
            Outcome(false, e.code)
        }
    }

    /**
     * The owner's known-answer test for a read-only tool. The expected text must be something the answer can only
     * contain if the tool really worked: not in the question, not in the tool's own name or description. Replacing
     * a test erases the proof of the old one in the same step, so a passed test never outlives its definition.
     */
    fun addFixture(id: String, tool: String, arguments: String, expect: String,
        match: McpMatch = McpMatch.EXACT): Outcome {
        val server = store.find(id) ?: return Outcome(false, "UNKNOWN_SERVER")
        val record = server.tools.firstOrNull { it.name == tool } ?: return Outcome(false, "UNKNOWN_TOOL")
        if (record.readOnlyHint != true) return Outcome(false, "NOT_READ_ONLY")
        val args = runCatching { JSONObject(arguments) }.getOrNull() ?: return Outcome(false, "FIXTURE_INVALID")
        val wanted = expect.trim()
        val echoed = listOf(args.toString(), record.name, record.description)
            .any { it.contains(wanted, ignoreCase = true) }
        val badSize = wanted.length !in MIN_EXPECT..MAX_EXPECT ||
            server.fixtures.count { it.tool != tool } >= MAX_FIXTURES
        if (badSize || echoed || McpSchema.violation(record.schema, args) != null) return Outcome(false,
            "FIXTURE_INVALID")
        store.update(id) { s ->
            s.copy(
                fixtures = s.fixtures.filter { f -> f.tool != tool } + McpFixture(tool, args.toString(), wanted, match),
                tools = s.tools.map { t -> if (t.name == tool) t.copy(fixture = FixtureResult.NONE, fixtureAt = 0,
                    verifiedHash = null) else t }
            )
        }
        return Outcome(true, "FIXTURE_ADDED")
    }

    private enum class Verdict { PASS, FAIL, KEEP, RESET }

    /**
     * Runs the server's known-answer tests. Only free, read-only tools whose contract is unchanged, that are not
     * already red, and whose test input matches their own schema are ever probed. The result says exactly how many
     * passed: all, some or none.
     */
    fun runFixtures(id: String): Outcome {
        val server = store.find(id) ?: return Outcome(false, "UNKNOWN_SERVER")
        if (server.fixtures.isEmpty()) return Outcome(true, "NO_FIXTURES")
        // a probe is a call; an unknown cost is not consent
        if (server.cost != McpCost.FREE) return Outcome(false, "COST_NOT_FREE")
        return try {
            val client = open(server).also { it.initialize() }
            val live = client.listTools().associateBy { it.name }
            var passed = 0
            val verdicts = server.fixtures.associate { f ->
                val tool = live[f.tool]
                val record = server.tools.firstOrNull { it.name == f.tool }
                val arguments = runCatching { JSONObject(f.arguments) }.getOrNull()
                f.tool to when {
                    tool == null || record == null -> Verdict.RESET          // the tool is gone: its proof is gone too
                    arguments == null -> Verdict.FAIL
                    // looked at again just before sending: the owner may have changed it meanwhile
                    !probeAllowed(id, f, tool.contractHash, arguments) -> Verdict.KEEP
                    else -> {
                        val reply = try {
                            ledger.send(server.id, f.tool, arguments, client, certainIfError = true)
                        } catch (e: McpFailure) {
                            // no test ran when the request never left
                            if (e.code in McpLedger.NOT_SENT) return@associate f.tool to Verdict.KEEP else null
                        } catch (_: Exception) { null }
                        val ok = reply != null && !reply.isError && !reply.truncated && !reply.unsupported &&
                            f.expect.length >= MIN_EXPECT && f.accepts(reply.text)
                        if (ok) passed++
                        if (ok) Verdict.PASS else Verdict.FAIL
                    }
                }
            }
            store.update(id) { s -> s.copy(tools = s.tools.map { t ->
                val verdict = verdicts[t.name] ?: return@map t
                val liveHash = live[t.name]?.contractHash
                when {
                    verdict == Verdict.RESET -> t.copy(fixture = FixtureResult.NONE, fixtureAt = 0, verifiedHash = null)
                    verdict == Verdict.KEEP -> t
                    // A test counts only for the exact contract just tested; if it moved, the proof is erased.
                    liveHash != t.contractHash -> t.copy(fixture = FixtureResult.NONE, fixtureAt = 0,
                        verifiedHash = null)
                    else -> t.copy(fixture = if (verdict == Verdict.PASS) FixtureResult.PASS else FixtureResult.FAIL,
                        fixtureAt = clock(), verifiedHash = if (verdict == Verdict.PASS) liveHash else null)
                }
            }) }
            val total = server.fixtures.size
            Outcome(passed == total,
                if (passed == total) "TESTED" else if (passed == 0) "NONE_PASSED" else "PARTIAL_PASSED",
                "$passed/$total")
        } catch (e: McpFailure) {
            Outcome(false, e.code)
        }
    }

    /** Read from the store again now: the owner may have changed the server, the test or the price meanwhile. */
    private fun probeAllowed(id: String, f: McpFixture, liveContract: String, arguments: JSONObject): Boolean {
        val server = store.find(id)
        val record = server?.tools?.firstOrNull { it.name == f.tool }
        return server != null && record != null && server.cost == McpCost.FREE && f in server.fixtures &&
            record.readOnlyHint == true && record.destructiveHint != true && record.contractHash == liveContract &&
            McpTrust.assess(server, record, clock()).color != McpColor.RED &&   // an earlier failed test keeps it red
            McpSchema.violation(record.schema, arguments) == null &&
            !McpFinancial.argumentsLookFinancial(arguments) && !McpFinancial.privateInput(arguments)
    }

    fun assess(server: McpServer, tool: ToolRecord) = McpTrust.assess(server, tool, clock())

    /** Calls still waiting for an answer or whose answer was lost: each is one sent call, never repeated by itself. */
    fun unresolved(id: String): List<McpLedger.Unresolved> = ledger.unresolved(id)

    /** The owner looked at the other end himself: one exact item (or all, when [key] is null) may be repeated. */
    fun clearUnknown(id: String, key: String? = null): Outcome =
        if (ledger.clear(id, key)) Outcome(true, "OK") else Outcome(false, "UNKNOWN_SERVER")

    /**
     * Calls one tool after re-reading its contract. [contract] is the hash the owner approved (it must still be the
     * recorded one and the live one: a changed tool is refused, because approval and test were for the old one). [mode]
     * READ accepts GREEN only; ACT accepts GREEN and YELLOW, never RED, and never a password, card or account number.
     * The arguments must fit the tool's own schema. Never retried; a call whose outcome is unknown is not repeated
     * until the owner clears that exact call. Owner permissions are read again at the moment of sending.
     */
    fun call(serverId: String, tool: String, arguments: JSONObject, mode: Mode, contract: String): Outcome {
        refusal.check(serverId, tool, arguments, mode, contract)?.let { return it }
        val server = store.find(serverId) ?: return Outcome(false, "UNKNOWN_SERVER")
        var calling = false
        return try {
            val client = open(server).also { it.initialize() }
            val live = client.listTools().firstOrNull { it.name == tool } ?: return Outcome(false, "UNKNOWN_TOOL")
            if (live.contractHash != contract) return Outcome(false, "CONTRACT_CHANGED")
            // The owner may have revoked, re-priced or changed the tool while the lists were read: look again.
            refusal.check(serverId, tool, arguments, mode, contract)?.let { return it }
            calling = true
            val result = ledger.send(serverId, tool, arguments, client, certainIfError = mode == Mode.READ)
            val code = when {
                result.isError && mode == Mode.ACT -> "OUTCOME_UNKNOWN_DO_NOT_REPEAT"
                result.isError -> "TOOL_ERROR"
                else -> "OK"
            }
            Outcome(!result.isError, code, result.text, result.truncated, result.unsupported, result.fullLength)
                .after(sent = true)
        } catch (e: McpFailure) {
            Outcome(false, e.code).after(sent = calling && e.sent)
        }
    }

    enum class Mode { READ, ACT }

    companion object {
        const val MIN_EXPECT = 4
        const val MAX_EXPECT = 200
        const val MAX_FIXTURES = 20
        const val MAX_ARGUMENTS = 20_000
    }
}
