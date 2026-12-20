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
    class Outcome(
        val ok: Boolean, val code: String, val text: String = "",
        val truncated: Boolean = false, val unsupported: Boolean = false, val fullLength: Int = text.length
    )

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
                        if (same) old!!.verifiedHash else null, t.inputNames, t.schemaText)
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
     * contain if the tool really worked: not in the question, not in the tool's own name or description. Replacing
     * a test erases the proof of the old one in the same step, so a passed test never outlives its definition.
     */
    fun addFixture(id: String, tool: String, arguments: String, expect: String, match: McpMatch = McpMatch.EXACT): Outcome {
        val server = store.find(id) ?: return Outcome(false, "UNKNOWN_SERVER")
        val record = server.tools.firstOrNull { it.name == tool } ?: return Outcome(false, "UNKNOWN_TOOL")
        if (record.readOnlyHint != true) return Outcome(false, "NOT_READ_ONLY")
        val args = runCatching { JSONObject(arguments) }.getOrNull() ?: return Outcome(false, "FIXTURE_INVALID")
        val wanted = expect.trim()
        val echoed = listOf(args.toString(), record.name, record.description)
            .any { it.contains(wanted, ignoreCase = true) }
        val badSize = wanted.length !in MIN_EXPECT..MAX_EXPECT || server.fixtures.size >= MAX_FIXTURES
        if (badSize || echoed || McpSchema.violation(record.schema, args) != null) return Outcome(false, "FIXTURE_INVALID")
        store.update(id) { s ->
            s.copy(
                fixtures = s.fixtures.filter { f -> f.tool != tool } + McpFixture(tool, args.toString(), wanted, match),
                tools = s.tools.map { t -> if (t.name == tool) t.copy(fixture = FixtureResult.NONE, fixtureAt = 0, verifiedHash = null) else t }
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
        if (server.cost != McpCost.FREE) return Outcome(false, "COST_NOT_FREE")   // a probe is a call; unknown cost is not consent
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
                    !probeAllowed(server, record, tool.contractHash, arguments) -> Verdict.KEEP
                    else -> {
                        val reply = try { dispatch(server.id, f.tool, arguments, client) } catch (e: McpFailure) {
                            if (e.code in NOT_SENT) return@associate f.tool to Verdict.KEEP else null   // no test ran
                        } catch (_: Exception) { null }
                        val ok = reply != null && !reply.isError && !reply.truncated && !reply.unsupported &&
                            f.expect.length >= MIN_EXPECT && matches(f, reply.text)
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
                    // A test counts only for the exact contract just tested; if it moved meanwhile, the proof is erased.
                    liveHash != t.contractHash -> t.copy(fixture = FixtureResult.NONE, fixtureAt = 0, verifiedHash = null)
                    else -> t.copy(fixture = if (verdict == Verdict.PASS) FixtureResult.PASS else FixtureResult.FAIL,
                        fixtureAt = clock(), verifiedHash = if (verdict == Verdict.PASS) liveHash else null)
                }
            }) }
            val total = server.fixtures.size
            Outcome(passed == total, if (passed == total) "TESTED" else if (passed == 0) "NONE_PASSED" else "PARTIAL_PASSED",
                "$passed/$total")
        } catch (e: McpFailure) {
            Outcome(false, e.code)
        }
    }

    private fun matches(f: McpFixture, text: String) =
        if (f.match == McpMatch.EXACT) text.trim() == f.expect else text.contains(f.expect)

    private fun probeAllowed(
        server: McpServer, record: ToolRecord, liveContract: String, arguments: JSONObject
    ): Boolean =
        record.readOnlyHint == true && record.destructiveHint != true && record.contractHash == liveContract &&
            McpTrust.assess(server, record, clock()).color != McpColor.RED &&   // an earlier failed test keeps it red
            McpSchema.violation(record.schema, arguments) == null &&
            !McpFinancial.argumentsLookFinancial(arguments)

    fun assess(server: McpServer, tool: ToolRecord) = McpTrust.assess(server, tool, clock())

    /** Calls still waiting for an answer or whose answer was lost: each is one sent call, never repeated by itself. */
    fun unresolved(id: String): List<Unresolved> = store.find(id)?.unknown.orEmpty().mapNotNull(::parseUnresolved)

    class Unresolved(val key: String, val at: Long, val tool: String)

    private fun parseUnresolved(entry: String): Unresolved? {
        val parts = entry.split(':', limit = 3)
        return if (parts.size < 2) null else Unresolved(parts[0], parts[1].toLongOrNull() ?: 0, parts.getOrElse(2) { "" })
    }

    /** The owner looked at the other end himself: one exact item (or all, when [key] is null) may be repeated again. */
    fun clearUnknown(id: String, key: String? = null): Outcome =
        if (store.update(id) { s -> s.copy(unknown = if (key == null) emptyList() else s.unknown.filterNot { it.startsWith("$key:") }) } == null)
            Outcome(false, "UNKNOWN_SERVER") else Outcome(true, "OK")

    /**
     * Records the intent to send BEFORE sending, in the same locked step that checks for an unresolved identical call.
     * If the intent cannot be stored nothing is sent. The record is removed only when the outcome is certain:
     * an answer arrived, or the request provably never left. Anything else (a lost reply, a crash, a cancel after the
     * send) stays recorded until the owner clears that exact item.
     */
    private fun dispatch(serverId: String, tool: String, arguments: JSONObject, client: McpClient): McpClient.CallResult {
        val key = McpToolDescriptor.sha256(serverId + "|" + tool + "|" + McpToolDescriptor.canonical(arguments))
        val entry = "$key:${clock()}:$tool"
        var verdict = ""
        try {
            store.update(serverId) { s ->
                verdict = when {
                    s.unknown.any { it.startsWith("$key:") } -> "OUTCOME_UNKNOWN_DO_NOT_REPEAT"
                    s.unknown.size >= MAX_UNRESOLVED -> "UNRESOLVED_LIMIT"
                    else -> ""
                }
                if (verdict.isEmpty()) s.copy(unknown = s.unknown + entry) else s
            } ?: throw McpFailure("UNKNOWN_SERVER")
        } catch (e: McpFailure) {
            throw e
        } catch (_: Exception) {
            throw McpFailure("STORE_UNAVAILABLE")       // nothing was sent
        }
        if (verdict.isNotEmpty()) throw McpFailure(verdict)
        val result = try {
            client.callTool(tool, arguments)
        } catch (e: McpFailure) {
            if (e.code != "OUTCOME_UNKNOWN") release(serverId, entry)   // refused before or by the server: certain
            throw e
        } catch (e: Exception) {
            throw McpFailure("OUTCOME_UNKNOWN", e.javaClass.simpleName)  // sent, answer unclear: stays recorded
        }
        release(serverId, entry)
        return result
    }

    private fun release(serverId: String, entry: String) {
        runCatching { store.update(serverId) { s -> s.copy(unknown = s.unknown - entry) } }
    }

    /**
     * Calls one tool after re-reading its contract. [contract] is the hash the owner approved (it must still be the
     * recorded one and the live one: a changed tool is refused, because approval and test were for the old one).
     * [mode] READ accepts GREEN only; ACT accepts GREEN and YELLOW, never RED, and never financial-looking input.
     * The arguments must fit the tool's own schema. Never retried; a call whose outcome is unknown is not repeated
     * until the owner clears that exact call. Owner permissions are read again at the moment of sending.
     */
    fun call(serverId: String, tool: String, arguments: JSONObject, mode: Mode, contract: String): Outcome {
        refusal(serverId, tool, arguments, mode, contract)?.let { return it }
        val server = store.find(serverId) ?: return Outcome(false, "UNKNOWN_SERVER")
        return try {
            val client = open(server).also { it.initialize() }
            val live = client.listTools().firstOrNull { it.name == tool } ?: return Outcome(false, "UNKNOWN_TOOL")
            if (live.contractHash != contract) return Outcome(false, "CONTRACT_CHANGED")
            // The owner may have revoked, re-priced or changed the tool while the lists were read: look again.
            refusal(serverId, tool, arguments, mode, contract)?.let { return it }
            val result = dispatch(serverId, tool, arguments, client)
            val code = if (result.isError) "TOOL_ERROR" else "OK"
            Outcome(!result.isError, code, result.text, result.truncated, result.unsupported, result.fullLength)
        } catch (e: McpFailure) {
            Outcome(false, e.code)
        }
    }

    /** Every reason to refuse before any request is made, from the owner's CURRENT stored state. */
    private fun refusal(serverId: String, tool: String, arguments: JSONObject, mode: Mode, contract: String): Outcome? {
        val server = store.find(serverId) ?: return Outcome(false, "UNKNOWN_SERVER")
        val record = server.tools.firstOrNull { it.name == tool } ?: return Outcome(false, "UNKNOWN_TOOL")
        if (record.contractHash != contract) return Outcome(false, "CONTRACT_CHANGED")
        val color = assess(server, record).color
        if (color == McpColor.RED) return Outcome(false, "RED_TOOL")
        if (mode == Mode.READ && color != McpColor.GREEN) return Outcome(false, "NEEDS_APPROVAL")
        if (arguments.toString().length > MAX_ARGUMENTS) return Outcome(false, "ARGUMENTS_TOO_LARGE")
        McpSchema.violation(record.schema, arguments)?.let { reason ->
            return Outcome(false, if (reason == "SCHEMA_UNAVAILABLE") reason else "INVALID_ARGUMENTS", reason)
        }
        if (record.readOnlyHint != true && McpFinancial.argumentsLookFinancial(arguments))
            return Outcome(false, "FINANCIAL_BLOCKED")
        return null
    }

    enum class Mode { READ, ACT }

    companion object {
        const val MIN_EXPECT = 4
        const val MAX_EXPECT = 200
        const val MAX_FIXTURES = 20
        const val MAX_ARGUMENTS = 20_000
        const val MAX_UNRESOLVED = 50
        private val NOT_SENT = setOf("OUTCOME_UNKNOWN_DO_NOT_REPEAT", "UNRESOLVED_LIMIT", "STORE_UNAVAILABLE", "UNKNOWN_SERVER", "STOPPED")
    }
}
