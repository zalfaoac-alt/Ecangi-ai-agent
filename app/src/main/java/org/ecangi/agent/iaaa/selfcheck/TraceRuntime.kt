package org.ecangi.agent.iaaa.selfcheck

import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal class TraceRuntime(val trace: TurnTrace, private val nanoTime: () -> Long = System::nanoTime) :
    AbstractCoroutineContextElement(Key) {
    private class ToolAttempt : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<ToolAttempt>
        var approval: TurnTrace.Policy? = null
    }

    class RequestAttempt(val request: Long, val attempt: Int) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<RequestAttempt>
        private var failure: Pair<Exception, Int>? = null
        private var ambiguous = false

        @Synchronized fun registerFailure(exception: Exception, index: Int) {
            val previous = failure
            if (previous != null && (previous.first !== exception || previous.second != index)) ambiguous = true
            failure = exception to index
        }

        @Synchronized fun consumeFailure(exception: Exception): Int? {
            val record = failure
            failure = null
            return record?.second?.takeIf { !ambiguous && record.first === exception }
        }
    }

    class TransportEvidence internal constructor(private val runtime: TraceRuntime,
                                                 private val provider: String, private val model: String,
                                                 private val evidence: RequestAttempt?) {
        private val started = runtime.start()
        private var failedIndex: Int? = null

        @Synchronized fun finish(cost: Long?, error: String?) {
            val index = runtime.trace.provider(provider, model, runtime.elapsed(started), error, cost,
                evidence?.request, evidence?.attempt)
            failedIndex = index.takeIf { error != null }
        }

        @Synchronized fun propagated(exception: IOException) {
            failedIndex?.let { evidence?.registerFailure(exception, it) }
        }
    }

    suspend fun transport(provider: String, model: String) =
        TransportEvidence(this, provider, model, coroutineContext[RequestAttempt])

    companion object Key : CoroutineContext.Key<TraceRuntime> {
        suspend fun recordTurn(store: TurnTraceStore?, trace: TurnTrace, storageFailure: (String) -> Unit,
                               block: suspend () -> AgentAnswer): AgentAnswer {
            if (store == null) return block()
            val scope = TraceRuntime(trace)
            val started = scope.start()
            val pending = try { withContext(Dispatchers.IO) { store.begin(trace) } }
                catch (_: IOException) { storageFailure("TRACE_START_UNAVAILABLE"); return block() }
            var result: AgentAnswer? = null
            var code: String? = null
            try {
                return withContext(scope) { block() }.also { result = it }
            } catch (e: Exception) {
                code = errorType(e)
                throw e
            } finally {
                val elapsed = scope.elapsed(started)
                val envelope = result?.text?.let(::envelope)
                try {
                    withContext(NonCancellable + Dispatchers.IO) {
                        store.record(trace, envelope?.optString("mode"), envelope?.opt("current") as? Boolean,
                            envelope?.optString("language"), code, elapsed, pending, terminal = result != null ||
                                code != null)
                    }
                } catch (_: IOException) { storageFailure("TRACE_FINISH_UNAVAILABLE") }
            }
        }

        suspend fun correction() { coroutineContext[Key]?.trace?.corrected() }

        suspend fun observedApproval(authorization: org.ecangi.agent.iaaa.ToolAuthorization, call: NativeToolCall,
                                     args: JSONObject, journal: org.ecangi.agent.iaaa.live.LiveExecutionJournal?): String? {
            journal?.waitingApproval(call.id, call.name)
            return approval(authorization.refusalCode(call, args))
        }

        suspend fun approval(decision: String?): String? {
            coroutineContext[ToolAttempt]?.approval =
                if (decision == null) TurnTrace.Policy.OWNER_APPROVED else TurnTrace.Policy.APPROVAL_REFUSED
            return decision
        }

        suspend fun refused(call: NativeToolCall, code: String) {
            val runtime = coroutineContext[Key] ?: return
            runtime.tool(call.name, call.arguments, null, code, runtime.start(), false,
                TurnTrace.Policy.NOT_DISPATCHED, TurnTrace.Receipt.NOT_EXECUTED)
        }

        suspend fun dispatch(call: NativeToolCall, schema: JSONObject?,
                             dispatch: suspend (() -> Unit) -> ToolExecutionRecord): ToolExecutionRecord {
            val runtime = coroutineContext[Key] ?: return dispatch {}
            val start = runtime.start()
            var dispatched = false
            var code: String? = null
            var receipt: ToolExecutionRecord? = null
            val probe = ToolAttempt()
            try {
                return withContext(probe) { dispatch { dispatched = true } }.also { r ->
                    receipt = r
                    if (!r.success) code = if (dispatched) failureCode(r.output) else r.output
                }
            } catch (e: Exception) {
                code = errorType(e)
                throw e
            } finally {
                val policy = probe.approval ?: if (dispatched) TurnTrace.Policy.AUTHORIZED_NATIVE_ROUTE
                    else TurnTrace.Policy.NOT_DISPATCHED
                val status = when {
                    !dispatched -> TurnTrace.Receipt.NOT_EXECUTED
                    receipt?.transportSuccess != true -> TurnTrace.Receipt.TRANSPORT_FAILED
                    receipt?.success != true -> TurnTrace.Receipt.RECEIPT_REJECTED
                    else -> TurnTrace.Receipt.RECEIPT_ACCEPTED
                }
                runtime.tool(call.name, call.arguments, schema, code, start, dispatched, policy, status)
            }
        }

        private fun failureCode(output: String): String {
            val receipt = envelope(output) ?: return "RECEIPT_INVALID"
            return receipt.optJSONObject("error")?.optString("code")?.takeIf(String::isNotBlank)
                ?: receipt.optString("code").takeIf(String::isNotBlank) ?: "UNKNOWN_ERROR"
        }

        private fun envelope(text: String): JSONObject? = try { JSONObject(text) }
            catch (_: JSONException) { null } // Non-envelope replies have no flags.

        private fun errorType(error: Exception): String = when (error) {
            is CancellationException -> "CANCELLED"
            is org.ecangi.agent.iaaa.spend.SpendMeter.BudgetReached -> "BUDGET_REACHED"
            is SocketTimeoutException -> "TIMEOUT"
            is java.net.UnknownHostException -> "NETWORK"
            is AuditFixtureFaults.HttpFault -> if (error.status == 429) "RATE_LIMIT" else "HTTP_5XX"
            is IOException -> "PROVIDER"
            else -> "UNKNOWN_ERROR"
        }
    }

    fun start(): Long = nanoTime()
    fun elapsed(start: Long): Long = ((nanoTime() - start).coerceAtLeast(0)) / 1_000_000

    fun wrap(delegate: LLMProvider): LLMProvider = object : org.ecangi.agent.iaaa.cite.WatchedProvider {
        override val watched = delegate
        override suspend fun complete(messages: JSONArray, tools: JSONArray,
            toolChoice: String): org.ecangi.agent.iaaa.ModelTurn {
            val started = start()
            var error: String? = null
            var requests: Int? = null
            val attempt = kotlin.coroutines.coroutineContext[RequestAttempt]
            var propagated: Int? = null
            try {
                return delegate.complete(messages, tools, toolChoice).also { requests = it.toolCalls.size }
            } catch (e: Exception) {
                error = errorType(e)
                propagated = attempt?.consumeFailure(e)
                throw e
            } finally {
                trace.model(tools.length(), elapsed(started), error, requests, attempt?.request, attempt?.attempt,
                    propagated)
            }
        }
    }

    fun tool(name: String, arguments: String, schema: JSONObject?, code: String?, start: Long, dispatched: Boolean,
             policy: TurnTrace.Policy, receipt: TurnTrace.Receipt) {
        val keys = try { JSONObject(arguments).keys().asSequence().toSet() } catch (_: JSONException) { emptySet() }
        trace.tool(name, keys, schema?.optJSONObject("properties")?.keys()?.asSequence()?.toSet().orEmpty(),
            code, elapsed(start), dispatched, policy, receipt)
    }
}
