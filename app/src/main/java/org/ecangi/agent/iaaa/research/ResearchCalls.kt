package org.ecangi.agent.iaaa.research

import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.ReturnedToolResult
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.ask
import org.ecangi.agent.iaaa.cognitive.DeepThinking
import org.ecangi.agent.iaaa.live.LiveExecutionJournal
import org.json.JSONArray
import org.json.JSONObject

/** Every call one research makes to the model or to a tool, counted, bounded and recorded in the planned order. */
internal class ResearchCalls(
    private val provider: LLMProvider, private val limits: ResearchRounds.Limits,
    private val dispatch: (suspend (NativeToolCall) -> ToolExecutionRecord)?, private val observationScope: String
) {
    private class Reply(val text: String?, val failure: Exception?)

    val records = mutableListOf<ToolExecutionRecord>()
    var providerFailure: Exception? = null
        private set
    var modelCalls = 0
        private set
    var toolCalls = 0
        private set
    /** The service said no, or may be asked nothing more: no further question leaves. */
    val refused get() = providerFailure is ProviderFailure.Unavailable

    fun countModelCall() { modelCalls++ }

    suspend fun tool(t: NativeTool, args: JSONObject): ToolExecutionRecord? = toolAll(listOf(t to args)).single()

    /** Null for a call beyond the budget. */
    suspend fun toolAll(calls: List<Pair<NativeTool, JSONObject>>): List<ToolExecutionRecord?> {
        val allowed = calls.take(maxOf(0, limits.toolCalls - toolCalls)).map { (t, args) ->
            t to NativeToolCall("deep:$observationScope:${++toolCalls}", t.definition.name, args.toString())
        }
        val done = together(limits.lanes, allowed.map { (t, call) -> suspend { execute(t, call) } })
        records += done
        return done + List(calls.size - done.size) { null }
    }

    private suspend fun execute(t: NativeTool, call: NativeToolCall): ToolExecutionRecord {
        coroutineContext.ensureActive()
        val args = JSONObject(call.arguments)
        val journal = if (dispatch == null) coroutineContext[LiveExecutionJournal] else null
        journal?.started(call.id, call.name)
        val record = try { dispatch?.invoke(call) ?: ReturnedToolResult.record(call, t.execute(args)) }
        catch (e: CancellationException) {
            journal?.cancelled(call.id, call.name)
            throw e
        } catch (e: Exception) {
            ToolExecutionRecord(call.id, call.name, false, JSONObject().put("error", e.javaClass.simpleName)
                .put("url", args.optString("url")).toString())
        }
        journal?.finished(call.id, call.name, record.transportSuccess, record.output)
        return record
    }

    /** A failed planning or extraction call only loses that branch; the report call decides the answer. */
    suspend fun complete(messages: JSONArray): String? = if (refused) null
        else together(1, listOf(suspend { ask(messages) })).map(::settle).single()

    suspend fun askAll(prompts: List<String>): List<String?> {
        if (refused) return prompts.map { null }
        // In strict order nothing is asked after a refusal. Side by side the others are on their way already, and a
        // repeated run must make the same steps whichever reply came first.
        val ended = AtomicBoolean()
        return together(minOf(limits.lanes, MODEL_LANES), prompts.map { prompt -> suspend {
            if (limits.lanes <= 1 && ended.get()) null else quickly { ask(plain(prompt)) }
                .also { if (it.failure is ProviderFailure.Unavailable) ended.set(true) }
        } }).map { reply -> reply?.let(::settle) }
    }

    /** Without deep thinking, and with a state of its own beside the others; a fence already up stays up. */
    private suspend fun <T> quickly(block: suspend () -> T): T {
        val route = coroutineContext[DeepThinking]
        return if (route == null || route.lastCallUsed) block() else withContext(DeepThinking()) { block() }
    }

    private suspend fun ask(messages: JSONArray): Reply = try {
        Reply(provider.ask(messages).content?.trim()?.takeIf { it.isNotEmpty() }, null)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Reply(null, e)
    }

    private fun settle(reply: Reply): String? {
        modelCalls++
        // An acknowledged later reply clears only a passing failure; the receipts of earlier failures remain.
        if (!refused) providerFailure = reply.failure
        reply.failure?.let {
            records += ToolExecutionRecord("deep-provider:$observationScope:$modelCalls", "deep_research_provider",
                false, JSONObject().put("error", it.javaClass.simpleName).toString())
        }
        return reply.text
    }

    private companion object { const val MODEL_LANES = 3 }
}

private fun plain(user: String): JSONArray = JSONArray()
    .put(JSONObject().put("role", "system").put("content", DeepResearchPrompts.SYSTEM))
    .put(JSONObject().put("role", "user").put("content", user))
