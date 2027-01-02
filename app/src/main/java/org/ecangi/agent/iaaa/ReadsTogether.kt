package org.ecangi.agent.iaaa

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONObject

/**
 * When the mind asks for several searches and pages at once they are fetched at the same time, so he waits for the
 * slowest and not for all of them. Only public reading that needs no yes of his; the results are then taken in the
 * order they were asked for, by the same path as any other.
 */
internal object ReadsTogether {
    private val READS = setOf("web_search", "read_web_page")

    /** The calls at the start of a batch that may go out together, each once; empty when there is nothing to gain. */
    fun of(calls: List<NativeToolCall>, seen: Set<String>, policy: RunPolicy, permits: (String) ->
        Boolean): List<NativeToolCall> =
        calls.takeWhile { call ->
            val arguments = StrictJson.objectOrNull(call.arguments) ?: JSONObject()
            call.name in READS && permits(call.name) && !policy.searchNeedsApproval(call.name, arguments) &&
                !policy.urlNeedsApproval(call.name, arguments)
        }.distinctBy { it.name + ":" + it.arguments }.filter { it.name + ":" + it.arguments !in seen }
            .takeIf { it.size > 1 }.orEmpty()

    suspend fun run(calls: List<NativeToolCall>, execute: suspend (NativeToolCall) -> ToolExecutionRecord): Map<String,
        ToolExecutionRecord> =
        coroutineScope { calls.map { call -> async { call.id to execute(call) } }.awaitAll().toMap() }
}
