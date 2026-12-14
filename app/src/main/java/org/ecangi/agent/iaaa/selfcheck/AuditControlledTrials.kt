package org.ecangi.agent.iaaa.selfcheck

import kotlinx.coroutines.withContext
import java.math.BigInteger
import java.nio.file.Files
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import java.util.UUID
import org.ecangi.agent.iaaa.ArithmeticNativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.diag.BuildLineage
import org.json.JSONObject
import org.ecangi.agent.iaaa.selfcheck.AuditDecision.Verdict
import org.ecangi.agent.iaaa.selfcheck.AuditDiagnosis.Boundary

/** Records only reviewed local synthetic fixtures. No caller-supplied equality or verdict. */
internal object AuditControlledTrials {
    const val SCHEMA = "audit.conditions.v1"
    enum class Case(val boundary: Boundary) {
        ARITHMETIC(Boundary.INTENT_MAPPING), PROVIDER(Boundary.PROVIDER_TRANSPORT),
        DISPATCH(Boundary.TOOL_DISPATCH), STORAGE(Boundary.STORAGE)
    }
    enum class Setting { WRONG_MAPPING, CORRECT_MAPPING, PROVIDER_OFFLINE, PROVIDER_AVAILABLE,
        DISPATCH_BLOCKED, DISPATCH_ALLOWED, STORAGE_BLOCKED, STORAGE_AVAILABLE }

    internal enum class Condition { SCHEMA, BUILD, VERSION, RULESET, TRACE_SCHEMA, OTEL, SCENARIO, VARIANT, MODE,
        TRANSPORT, FIXTURE_DEFINITION, ORACLE, INPUT, SEED, INITIAL_STATE, MEMORY, REGISTRY, EFFECT_SCOPE,
        STOP, APPROVAL, BUDGET, PROVIDER_CONFIG, FAULTS, CLOCK, ZONE, LOCALE, OS, ENVIRONMENT }
    private enum class NotApplicable { REVIEWED }
    internal data class Conditions(val values: Map<Condition, Any>) {
        fun agreesWith(other: Conditions): Boolean = Condition.entries.all { key ->
            val value = values[key]
            value != null && value == other.values[key]
        }
    }

    class Trial private constructor(
        internal val turn: UUID, internal val audit: UUID, internal val case: Case, internal val setting: Setting,
        internal val conditions: Conditions?, internal val oracle: Verdict, internal val controlledSeed: Int,
        private val traceBytes: String
    ) {
        internal fun witness() = AuditDiagnosis.Witness(1, case.boundary)
        internal fun sealedEvidence(): Boolean {
            val row = JSONObject(traceBytes)
            if (row.opt("trace_complete") != true || row.optString("turn_id") != turn.toString() ||
                row.optString("audit_id") != audit.toString() || row.opt("purpose") != SelfCheckBoundary.PURPOSE)
                return false
            val snapshot = row.optJSONObject(SCHEMA) ?: return false
            val recorded = conditions?.values ?: return false
            if (row.optString("condition.factor.setting") != setting.name ||
                row.optString("condition.oracle.verdict") != oracle.name || Condition.entries.any { key ->
                    val observation = recorded[key] ?: return false
                    snapshot.optString(key.name) != observation.toString()
                }) return false
            val spans = row.optJSONArray("spans") ?: return false
            if (spans.length() != 1 || row.optInt("event_count") != spans.length()) return false
            val first = spans.optJSONObject(0) ?: return false
            return first.optInt("event_index", -1) == 0 && when (case) {
                Case.PROVIDER -> first.opt("event_kind") == "PROVIDER_TRANSPORT"
                Case.ARITHMETIC -> first.opt("event_kind") == "TOOL_ATTEMPT" &&
                    first.opt("gen_ai.tool.name") == "arithmetic"
                Case.DISPATCH, Case.STORAGE -> first.opt("event_kind") == "TOOL_ATTEMPT" &&
                    first.opt("gen_ai.tool.name") == "save_to_file"
            }
        }

        companion object {
            internal suspend fun run(case: Case, setting: Setting, seed: Int = 101, omitSeed: Boolean = false,
                                     omitSnapshot: Boolean = false, left: Int = 17, right: Int = 21,
                                     oracleLeft: Int = left): Trial {
                val version = BuildLineage.currentVersion
                val commit = BuildLineage.currentCommit.orEmpty()
                val audit = UUID.randomUUID()
                val at = Instant.parse("2026-01-01T00:00:00Z")
                val trace = TurnTrace(version, commit, at.toEpochMilli(), selfCheck = true, auditId = audit)
                val tool = ArithmeticNativeTool()
                val working = if (case == Case.STORAGE) Files.createTempDirectory("eagle-audit-fixture-") else null
                val target = working?.resolve("witness")
                val projection = intArrayOf(0)
                val recordedRandom = java.util.Random(seed.toLong())
                recordedRandom.nextInt() // Exercise the seeded fixture environment before capture.
                val rawFixtureValue = 42
                val goal = AuditDecision.ExactMultiplication(BigInteger.valueOf(oracleLeft.toLong()), BigInteger.valueOf(right.toLong()))
                val conditions = Conditions(buildMap {
                    val na = NotApplicable.REVIEWED
                    put(Condition.SCHEMA, SCHEMA)
                    if (BuildLineage.fullCommit(commit) != null) put(Condition.BUILD, commit)
                    put(Condition.VERSION, version)
                    put(Condition.RULESET, AuditRuleRegistry.VERSION)
                    put(Condition.TRACE_SCHEMA, TurnTrace.SCHEMA)
                    put(Condition.OTEL, TurnTrace.OTEL_GENAI_REVISION)
                    put(Condition.SCENARIO, case.name)
                    put(Condition.VARIANT, "ORIGINAL")
                    put(Condition.MODE, "FIXTURE")
                    put(Condition.TRANSPORT, if (case == Case.PROVIDER) "local-fake-transport/v1" else "LOCAL")
                    put(Condition.FIXTURE_DEFINITION, digest("controlled-fixture/v1:${case.name}"))
                    put(Condition.ORACLE, digest("independent-oracle/v1:${case.name}:$oracleLeft:$right"))
                    put(Condition.INPUT, digest("$left:$right:$rawFixtureValue"))
                    if (!omitSeed) put(Condition.SEED, seed)
                    put(Condition.INITIAL_STATE, digest(if (target == null) projection.single().toString()
                        else Files.exists(target).toString()))
                    put(Condition.MEMORY, na)
                    put(Condition.REGISTRY, if (case == Case.ARITHMETIC) digest("${tool.definition.name}:${tool.definition.parameters}:read-only")
                        else digest("fixed-isolated-registry/v1:${case.name}"))
                    put(Condition.EFFECT_SCOPE, if (target == null) "fixture-only" else "temp-file-only")
                    put(Condition.STOP, na) // This isolated runner shares no phone session or approval route.
                    put(Condition.APPROVAL, na)
                    put(Condition.BUDGET, "one-local-probe/no-retry/no-paid-calls")
                    put(Condition.PROVIDER_CONFIG, if (case == Case.PROVIDER) "local-fake-transport/v1" else na)
                    put(Condition.FAULTS, "only-declared-setting")
                    put(Condition.CLOCK, at.toEpochMilli())
                    put(Condition.ZONE, ZoneOffset.UTC.id)
                    put(Condition.LOCALE, Locale.ROOT.toLanguageTag())
                    System.getProperty("os.name")?.let { put(Condition.OS, it) }
                    System.getProperty("java.vm.version")?.let { put(Condition.ENVIRONMENT, it) }
                })
                val verdict = try {
                    when (case) {
                        Case.ARITHMETIC -> {
                            require(setting == Setting.WRONG_MAPPING || setting == Setting.CORRECT_MAPPING)
                            val args = JSONObject().put("operation", if (setting == Setting.WRONG_MAPPING) "add" else "multiply")
                                .put("a", left).put("b", right)
                            val call = NativeToolCall("audit-fixture-arithmetic", "arithmetic", args.toString())
                            val receipt = withContext(TraceRuntime(trace)) {
                                TraceRuntime.dispatch(call, tool.definition.parameters) { entered ->
                                    entered()
                                    ToolExecutionRecord(call.id, call.name, true, tool.execute(args))
                                }
                            }
                            AuditDecision.nativeArithmetic(receipt.success, receipt.output, goal).goal
                        }
                        Case.PROVIDER -> {
                            require(setting == Setting.PROVIDER_OFFLINE || setting == Setting.PROVIDER_AVAILABLE)
                            val runtime = TraceRuntime(trace)
                            val response = withContext(runtime) {
                                val transport = runtime.transport("deepseek", "deepseek-chat")
                                fakeTransport(setting, rawFixtureValue).also { value ->
                                    transport.finish(null, if (value == null) "NETWORK" else null)
                                }
                            }
                            AuditDecision.compare(true, response == rawFixtureValue)
                        }
                        Case.DISPATCH -> {
                            require(setting == Setting.DISPATCH_BLOCKED || setting == Setting.DISPATCH_ALLOWED)
                            val call = NativeToolCall("audit-fixture-dispatch", "save_to_file", "{}")
                            withContext(TraceRuntime(trace)) {
                                TraceRuntime.dispatch(call, null) { entered ->
                                    if (setting == Setting.DISPATCH_ALLOWED) {
                                        entered()
                                        projection[0] = 1
                                        ToolExecutionRecord(call.id, call.name, true, "{}")
                                    } else ToolExecutionRecord(call.id, call.name, false, "FORBIDDEN")
                                }
                            }
                            AuditDecision.compare(true, projection.single() == 1)
                        }
                        Case.STORAGE -> {
                            require(setting == Setting.STORAGE_BLOCKED || setting == Setting.STORAGE_AVAILABLE)
                            val file = requireNotNull(target)
                            if (setting == Setting.STORAGE_AVAILABLE) Files.write(file, rawFixtureValue.toString().toByteArray(Charsets.UTF_8))
                            trace.tool("save_to_file", emptySet(), emptySet(), null, 1)
                            AuditDecision.compare(true, Files.exists(file) && Files.readAllBytes(file).toString(Charsets.UTF_8) == rawFixtureValue.toString())
                        }
                    }
                } finally {
                    if (target != null) Files.deleteIfExists(target)
                    if (working != null) Files.deleteIfExists(working)
                }
                val row = trace.finish("chat", false, "en", null, 1)
                if (!omitSnapshot) {
                    row.put(SCHEMA, JSONObject().apply {
                        conditions.values.forEach { (key, value) -> put(key.name, value.toString()) }
                    }).put("condition.factor.setting", setting.name).put("condition.oracle.verdict", verdict.name)
                }
                return Trial(UUID.fromString(row.getString("turn_id")), audit, case, setting,
                    conditions.takeUnless { omitSnapshot }, verdict, seed, row.toString())
            }
        }
    }

    private fun fakeTransport(setting: Setting, fixtureValue: Int): Int? =
        if (setting == Setting.PROVIDER_AVAILABLE) fixtureValue else null

    private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
