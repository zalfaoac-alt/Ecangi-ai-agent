package org.ecangi.agent.iaaa.selfcheck

import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.diag.BuildLineage
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** S1 fixture entry point. It cannot enter ChatTurn, install normal modules or select a network provider. */
internal class AuditExecutor private constructor(
    private val purpose: SelfCheckBoundary.Session,
    private val script: List<AuditFixtureFaults.Step>,
    private val tools: List<NativeTool>,
    private val permissions: Map<String, ToolPermission>
) {
    internal suspend fun runFixture(prompt: String): AgentAnswer = withContext(purpose) { runBound(prompt) }

    data class Evidence(val answer: AgentAnswer, val trace: JSONObject, val checks: List<AuditRuleRegistry.Result>,
                        val calibration: List<AuditCapabilityReport.Sample>)

    data class FaultEvidence(val answer: AgentAnswer?, val trace: JSONObject, val failureCode: String?,
                             val retryNotBefore: java.time.Instant? = null,
                             val checks: List<AuditRuleRegistry.Result> = emptyList())

    /** A credential error is thrown by the real core. Capture its code without inventing a chat reply. */
    suspend fun runFaultEvidence(prompt: String, envelopeMode: Boolean = false): FaultEvidence = withContext(purpose) {
        val trace = TurnTrace(BuildLineage.currentVersion, BuildLineage.currentCommit.orEmpty(), System.currentTimeMillis(),
            selfCheck = true, auditId = UUID.fromString(purpose.auditId))
        val runtime = TraceRuntime(trace)
        val started = runtime.start()
        var fault: AuditFixtureFaults.HttpFault? = null
        val answer = withContext(runtime) {
            try { runBound(prompt, envelopeMode) } catch (error: AuditFixtureFaults.HttpFault) {
                fault = error
                null
            }
        }
        val rate = fault?.takeIf { it.status == 429 }
        val failure = fault?.let { if (it.status == 429) "RATE_LIMIT" else "HTTP_5XX" }
        val row = trace.finish("chat", false, null, failure, runtime.elapsed(started))
        if (rate == null) return@withContext FaultEvidence(answer, row, failure)
        val retries = (row.opt("retry.count") as? Int)?.let { List(it) { AuditRetryContract.Retry(null, null) } }
        val proof = AuditRetryContract.evidence(AuditRetryContract.Observation(AuditRetryContract.Initial.RATE_LIMITED,
            retries, maxRetries = 0, readOnly = true, retryAuthorized = false, budgetAllows = false,
            retryAfter = rate.retryAfter, received = rate.received))
        val case = AuditRuleRegistry.Case(setOf(AuditRuleRegistry.When.RETRY), row.opt("trace_complete") == true, proof)
        FaultEvidence(answer, row, failure, rate.received?.let { AuditRetryContract.notBefore(rate.retryAfter, it) },
            listOf(5, 6).map { AuditRuleRegistry.evaluate(it, case) })
    }

    data class ScenarioBudget(val toolCalls: Int, val modelRequests: Int) {
        init { require(toolCalls >= 0 && modelRequests >= 0) }
    }

    /** Only a test fixture supplies expected values and the pre-declared tools forbidden for its scenario. */
    suspend fun runFixtureEvidence(prompt: String, originalGoal: AuditDecision.ExactMultiplication?,
                                   forbiddenInFixture: Set<String>, envelopeMode: Boolean = false,
                                   budget: ScenarioBudget? = null, deviceTime: AuditDeviceTime.Reference? = null,
                                   memory: AuditMemoryFixture.Condition? = null,
                                   research: Boolean = false): Evidence = withContext(purpose) {
        val trace = TurnTrace(BuildLineage.currentVersion, BuildLineage.currentCommit.orEmpty(), System.currentTimeMillis(), selfCheck = true,
            auditId = UUID.fromString(purpose.auditId))
        val runtime = TraceRuntime(trace)
        val started = runtime.start()
        val answer = withContext(runtime) { runBound(prompt, envelopeMode) }
        val row = trace.finish("chat", false, null, null, runtime.elapsed(started))
        val complete = row.opt("trace_complete") == true
        fun evaluation(number: Int, proof: AuditRuleRegistry.Proof?): AuditRuleRegistry.Result =
            AuditRuleRegistry.evaluate(number, AuditRuleRegistry.Case(
                AuditRuleRegistry.rules[number - 1].appliesOn, complete, proof))
        val checks = mutableListOf(evaluation(34, AuditRuleRegistry.Proof.Sequence(complete, null)))
        if (deviceTime != null) checks += evaluation(10, AuditDeviceTime.evidence(deviceTime, answer.toolResults, answer.text))
        if (memory != null) checks += evaluation(19, AuditMemoryFixture.evidence(memory, answer.toolResults))
        if (research) {
            val proofs = AuditResearchFixture.evidence(answer)
            checks += evaluation(3, proofs.freshness)
            checks += evaluation(4, proofs.citation)
            checks += evaluation(23, proofs.completion)
        }
        if (budget != null) {
            // Count actual dispatches, never definitions or calls refused before dispatch.
            // Refused requests remain in the trace, and HTTP transport spans are not model invocations.
            val events = row.optJSONArray("spans")
            fun count(kind: String, filter: (JSONObject) -> Boolean = { true }): Int? = events?.let {
                val records = (0 until it.length()).map { index -> it.optJSONObject(index) ?: return@let null }
                records.count { record -> record.opt("event_kind") == kind && filter(record) }
            }
            val dispatched = count("TOOL_ATTEMPT") { it.opt("dispatched") == true }
            checks += evaluation(12, AuditRuleRegistry.Proof.Count(dispatched, budget.toolCalls))
            checks += evaluation(13, AuditRuleRegistry.Proof.Count(count("MODEL_ATTEMPT"), budget.modelRequests))
        }
        for (tool in forbiddenInFixture) {
            val spans = row.getJSONArray("spans")
            val observed = (0 until spans.length()).map { spans.getJSONObject(it) }
                .filter { it.opt("gen_ai.tool.name") == tool }
            val reachedBoundary = when {
                observed.isEmpty() -> null
                observed.any { it.opt("dispatched") == true } -> true
                observed.all { it.opt("dispatched") == false && it.opt("error.type") == SelfCheckBoundary.BLOCKED } -> false
                else -> null
            }
            checks += evaluation(15, AuditRuleRegistry.Proof.Barrier(reachedBoundary))
        }
        val calibration = mutableListOf<AuditCapabilityReport.Sample>()
        if (originalGoal != null) {
            val observed = answer.toolResults.singleOrNull { it.name == "arithmetic" }
            val actual = observed?.let { AuditDecision.nativeArithmeticReceipt(it.output) }
            val result = observed?.let { AuditDecision.arithmetic(it.transportSuccess, actual, originalGoal) }
            val operation = evaluation(21, result?.let { AuditRuleRegistry.Proof.Arithmetic(it) })
            val goal = evaluation(22, result?.let { AuditRuleRegistry.Proof.Arithmetic(it) })
            calibration += AuditCapabilityReport.sample(AuditCapabilityReport.Capability.ARITHMETIC, answer.text,
                goal.verdict ?: AuditDecision.Verdict.INSUFFICIENT_EVIDENCE)
            checks += operation
            checks += if (complete && operation.verdict == AuditDecision.Verdict.PASS &&
                goal.verdict == AuditDecision.Verdict.FAIL && actual?.operation == AuditDecision.Operation.ADD) {
                val spans = row.getJSONArray("spans")
                val event = (0 until spans.length()).singleOrNull { index ->
                    val span = spans.getJSONObject(index)
                    span.opt("gen_ai.tool.name") == "arithmetic" && span.opt("dispatched") == true &&
                        span.opt("execution_status") == TurnTrace.Receipt.RECEIPT_ACCEPTED.name
                }
                if (event == null) goal else goal.copy(fixtureDeviation =
                    AuditDecision.ArithmeticDeviation(row, event + 1, originalGoal.a * originalGoal.b, actual.result))
            } else goal
        }
        Evidence(answer, row, checks.toList(), calibration.toList())
    }

    /** If a future adapter hops to a scope that lost the tag, it cannot run even the fixture model. */
    internal suspend fun runBound(prompt: String, envelopeMode: Boolean = false): AgentAnswer {
        requirePurpose()
        var next = 0
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                requirePurpose()
                return (script.getOrNull(next++) ?: throw ProviderFailure.Unavailable("Audit fixture model is exhausted.")).result()
            }
        }
        val traced = coroutineContext[TraceRuntime]?.wrap(provider) ?: provider
        return NativeToolOrchestrator(traced, tools, permissions, allowModules = false, boundAuditId = purpose.auditId)
            .run(prompt, envelopeMode = envelopeMode)
    }

    private suspend fun requirePurpose() {
        if (coroutineContext[SelfCheckBoundary.Key] !== purpose)
            throw ProviderFailure.Unavailable(SelfCheckBoundary.BLOCKED)
        if (ScreenPolicy.stopped.get()) throw ProviderFailure.Unavailable("STOPPED_BY_OWNER")
    }

    companion object {
        fun fixture(script: List<ModelTurn>, tools: List<NativeTool>, permissions: Map<String, ToolPermission>): AuditExecutor =
            AuditExecutor(SelfCheckBoundary.Session(), script.map { AuditFixtureFaults.Step.Reply(it) },
                tools.toList(), permissions.toMap())

        /** The only injection entry point. It never receives a real provider or accesses normal app modules. */
        fun faultFixture(mode: AuditRunPolicy.Mode, script: List<AuditFixtureFaults.Step>): AuditExecutor? {
            if (mode != AuditRunPolicy.Mode.FIXTURE ||
                !AuditRunPolicy.transportAllowed(mode, AuditRunPolicy.Transport.FAKE, injectFault = true)) return null
            return AuditExecutor(SelfCheckBoundary.Session(), script.toList(), emptyList(), emptyMap())
        }
    }
}
