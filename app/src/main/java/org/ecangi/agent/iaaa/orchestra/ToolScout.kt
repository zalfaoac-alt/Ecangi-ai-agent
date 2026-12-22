package org.ecangi.agent.iaaa.orchestra

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import org.ecangi.agent.iaaa.composio.ComposioClient
import org.ecangi.agent.iaaa.composio.ComposioFailure
import org.ecangi.agent.iaaa.mcp.McpFailure
import org.ecangi.agent.iaaa.mcp.McpRegistrySource
import kotlin.coroutines.coroutineContext

/** Where the scout looks. Each function is asked again before every use, so a switched-off module is not used. */
internal interface ScoutPorts {
    fun phone(): List<ToolOption>
    fun knownMcp(): List<ToolOption>
    fun composioOn(): Boolean
    fun composioSearch(need: String): List<ComposioClient.Hit>
    fun composioCatalog(): List<ComposioClient.Toolkit>
    fun registryOn(): Boolean
    fun registrySearch(topic: String): List<McpRegistrySource.Candidate>
    fun knownUrls(): Set<String>
}

/**
 * Looks for the tools of every step in all sources. One source that fails or is slow never hides the others: what it
 * found so far is kept and its state is reported. Unknown servers are searched only for steps nothing usable covers.
 */
internal class ToolScout(
    private val ports: ScoutPorts, private val picker: ToolPicker,
    private val composioMs: Long = COMPOSIO_MS, private val registryMs: Long = REGISTRY_MS
) {
    class Result(val picks: List<List<ToolPicker.Pick>>, val sources: Map<String, String>) {
        val found: Boolean get() = picks.any { it.isNotEmpty() }
        /** Every outside source that was asked failed, so "nothing found" would not be true. */
        val blind: Boolean get() = !found && sources.values.any { it !in QUIET }
    }

    suspend fun look(request: ToolRequest, discovered: (List<String>) -> Unit = {}): Result {
        val sources = linkedMapOf(PHONE to OK, MCP to OK)
        val local = read(sources, PHONE, ports::phone) + read(sources, MCP, ports::knownMcp)
        val cloud = Findings(request.steps.size)
        val state = when {
            request.onPhoneOnly -> NOT_ASKED
            !ports.composioOn() -> OFF
            else -> bounded(composioMs) { askComposio(request, cloud) }
        }
        sources[COMPOSIO] = state
        discovered(cloud.all().filter { it.key.startsWith(ToolOption.COMPOSIO) }.map { it.title })
        val first = pick(request, local, cloud)
        val open = request.steps.indices.filter { i ->
            first[i].none { it.option.readiness < Readiness.NEEDS_CONNECTION }
        }
        sources[REGISTRY] = when {
            request.onPhoneOnly || open.isEmpty() -> NOT_ASKED
            !ports.registryOn() -> OFF
            else -> bounded(registryMs) { askRegistry(request, open, cloud) }
        }
        return Result(if (open.isEmpty()) first else pick(request, local, cloud), sources)
    }

    private fun pick(request: ToolRequest, local: List<ToolOption>, cloud: Findings) =
        request.steps.mapIndexed { i, step ->
            picker.order(step.need + " " + step.topic, local + cloud.of(i), (i + 1) in request.feeding)
        }

    private fun askComposio(request: ToolRequest, into: Findings) {
        // The list of connections is useful but not required: without it the search's own flag is used.
        val catalog = runCatching { ports.composioCatalog() }.onFailure { rethrowStop(it) }.getOrNull()
        request.steps.forEachIndexed { i, step ->
            if (!ports.composioOn()) throw McpFailure(OFF)
            into.add(i, ToolSources.composio(ports.composioSearch(step.need), catalog))
        }
    }

    private fun askRegistry(request: ToolRequest, open: List<Int>, into: Findings) {
        val known = ports.knownUrls()
        // The registry matches names, not meaning, so it is asked for the topic word only.
        open.filter { request.steps[it].topic.isNotEmpty() }.forEach { i ->
            if (!ports.registryOn()) throw McpFailure(OFF)
            into.add(i, ToolSources.leads(ports.registrySearch(request.steps[i].topic), known))
        }
    }

    private suspend fun bounded(limit: Long, ask: () -> Unit): String = runCatching {
        withTimeoutOrNull(limit) { runInterruptible(Dispatchers.IO) { ask() } }?.let { OK } ?: SLOW
    }.getOrElse {
        // A request cut off by the owner's Stop may surface as a network error: the Stop is what counts.
        coroutineContext.ensureActive()
        rethrowStop(it)
        code(it)
    }

    private fun read(sources: MutableMap<String, String>, name: String, ask: () -> List<ToolOption>) =
        runCatching(ask).getOrElse { sources[name] = code(it); emptyList() }

    private fun rethrowStop(e: Throwable) {
        if (e is CancellationException || e is InterruptedException) throw e
    }

    private fun code(e: Throwable): String = when (e) {
        is ComposioFailure -> e.code.name
        is McpFailure -> e.code
        else -> "PROVIDER"
    }

    /** Filled by one source at a time; a source cut off by its time limit may still be finishing one answer. */
    private class Findings(steps: Int) {
        private val rows = List(steps) { mutableListOf<ToolOption>() }
        @Synchronized fun add(step: Int, options: List<ToolOption>) { rows[step] += options }
        @Synchronized fun of(step: Int): List<ToolOption> = rows[step].toList()
        @Synchronized fun all(): List<ToolOption> = rows.flatten()
    }

    companion object {
        const val PHONE = "phone"
        const val MCP = "known_mcp_servers"
        const val COMPOSIO = "composio"
        const val REGISTRY = "mcp_registry"
        const val OK = "OK"
        const val OFF = "SWITCHED_OFF"
        const val NOT_ASKED = "NOT_ASKED"
        const val SLOW = "TIME_LIMIT"
        private val QUIET = setOf(OK, OFF, NOT_ASKED)
        private const val COMPOSIO_MS = 25_000L
        private const val REGISTRY_MS = 12_000L
    }
}
