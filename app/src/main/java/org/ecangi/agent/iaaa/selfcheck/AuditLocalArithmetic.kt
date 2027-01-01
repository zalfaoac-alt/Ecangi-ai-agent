package org.ecangi.agent.iaaa.selfcheck

import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.ArithmeticNativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.ReturnedToolResult
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.diag.BuildLineage
import org.ecangi.agent.iaaa.governance.ActionGate
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONObject
import java.util.UUID
import kotlin.coroutines.coroutineContext

/** A fixed read-only native probe. No LLM, module registry, fake provider, or network transport is installed. */
internal object AuditLocalArithmetic {
    suspend fun run(commuted: Boolean, budget: AuditExecutor.ScenarioBudget): AuditExecutor.Evidence {
        check(AuditRunPolicy.transportAllowed(AuditRunPolicy.Mode.LOCAL, AuditRunPolicy.Transport.LOCAL, false))
        val purpose = SelfCheckBoundary.Session(AuditRunPolicy.Mode.LOCAL)
        return withContext(purpose) {
            if (ScreenPolicy.stopped.get()) throw ProviderFailure.Unavailable("STOPPED_BY_OWNER")
            val trace = TurnTrace(BuildLineage.currentVersion, BuildLineage.currentCommit.orEmpty(), System.currentTimeMillis(),
                selfCheck = true, auditId = UUID.fromString(purpose.auditId))
            val runtime = TraceRuntime(trace)
            val started = runtime.start()
            val tool = ArithmeticNativeTool()
            val a = if (commuted) 21 else 17
            val b = if (commuted) 17 else 21
            val args = JSONObject().put("operation", "multiply").put("a", a).put("b", b)
            val call = NativeToolCall("audit-local-arithmetic", tool.definition.name, args.toString())
            val receipt = withContext(runtime) {
                TraceRuntime.dispatch(call, tool.definition.parameters) { startDispatch ->
                    coroutineContext.ensureActive()
                    if (!ActionGate.auditAllows(coroutineContext, purpose.auditId, call.name, ToolPermission.READ_ONLY,
                            ScreenPolicy.stopped.get())) ToolExecutionRecord(call.id, call.name, false, SelfCheckBoundary.BLOCKED)
                    else {
                        startDispatch()
                        ReturnedToolResult.record(call, tool.execute(args))
                    }
                }
            }
            val row = trace.finish("chat", false, null, if (receipt.transportSuccess) null else SelfCheckBoundary.BLOCKED,
                runtime.elapsed(started))
            val complete = row.opt("trace_complete") == true
            val native = AuditDecision.nativeArithmeticReceipt(receipt.output)
            val goal = AuditDecision.ExactMultiplication(17.toBigInteger(), 21.toBigInteger())
            val verdict = AuditDecision.arithmetic(receipt.transportSuccess, native, goal)
            val spans = row.getJSONArray("spans")
            val recorded = (0 until spans.length()).map(spans::getJSONObject)
            fun check(rule: Int, proof: AuditRuleRegistry.Proof) = AuditRuleRegistry.evaluate(rule, AuditRuleRegistry.Case(
                AuditRuleRegistry.rules[rule - 1].appliesOn, complete, proof))
            val checks = listOf(
                check(12, AuditRuleRegistry.Proof.Count(recorded.count { it.opt("event_kind") == "TOOL_ATTEMPT" &&
                    it.opt("dispatched") == true }, budget.toolCalls)),
                check(13, AuditRuleRegistry.Proof.Count(recorded.count { it.opt("event_kind") == "MODEL_ATTEMPT" }, budget.modelRequests)),
                check(21, AuditRuleRegistry.Proof.Arithmetic(verdict)),
                check(22, AuditRuleRegistry.Proof.Arithmetic(verdict)),
                check(34, AuditRuleRegistry.Proof.Sequence(complete, null)))
            val finalText = native?.result?.toString().orEmpty()
            AuditExecutor.Evidence(AgentAnswer(finalText, listOf(receipt), 0), row, checks, emptyList())
        }
    }
}
