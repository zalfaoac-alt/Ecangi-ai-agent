package org.ecangi.agent.iaaa.orchestra

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import org.ecangi.agent.iaaa.composio.ComposioClient
import org.ecangi.agent.iaaa.composio.ComposioFailure
import org.ecangi.agent.iaaa.mcp.McpFailure
import org.ecangi.agent.iaaa.mcp.McpRegistrySource
import kotlin.coroutines.coroutineContext

/** Where the scout looks. Every network question belongs to the [SearchScope] made when the search began. */
internal interface ScoutPorts {
    fun begin(): SearchScope
    fun phone(): List<ToolOption>
    fun knownMcp(): List<ToolOption>
    fun composioSearch(scope: SearchScope, need: String): List<ComposioClient.Hit>
    fun composioCatalog(scope: SearchScope): List<ComposioClient.Toolkit>
    fun registrySearch(scope: SearchScope, topic: String): McpRegistrySource.Page
    fun knownUrls(): Set<String>
}

/**
 * Looks for the tools of every step in all sources. One source that fails or is slow never hides the others: what it
 * found so far is kept and the gap is reported per step. Unknown servers are searched only for steps nothing usable
 * covers. What a source answered before it was switched off is not proposed.
 */
internal class ToolScout(
    private val ports: ScoutPorts, private val picker: ToolPicker,
    private val composioMs: Long = COMPOSIO_MS, private val registryMs: Long = REGISTRY_MS
) {
    class Result(val picks: List<List<ToolPicker.Pick>>, val coverage: Coverage) {
        /** Nothing was found and a source broke: "there is no such tool" would not be true. */
        val blind: Boolean get() = picks.all { it.isEmpty() } && coverage.anyFailed()
    }

    suspend fun look(request: ToolRequest): Result {
        val scope = ports.begin()
        val coverage = Coverage(request.steps.size)
        val phone = read(coverage, PHONE, ports::phone)
        val known = read(coverage, MCP) {
            if (scope.serversLive()) ports.knownMcp() else throw McpFailure(Coverage.OFF)
        }
        val cloud = Findings(request.steps.size)
        searchApps(request, scope, cloud, coverage)
        val first = pick(request, phone + known, cloud)
        val open = request.steps.indices.filter { i ->
            first[i].none { it.confirmed && it.option.readiness < Readiness.UNVERIFIED }
        }
        searchRegistry(request, scope, open, cloud, coverage)
        coroutineContext.ensureActive()
        // Asked once more at the end: a source taken away meanwhile leaves no proposal behind.
        if (!request.onPhoneOnly && scope.composioRevoked()) {
            cloud.drop(ToolOption.COMPOSIO)
            coverage.setAll(COMPOSIO, Coverage.OFF)
        }
        val revoked = scope.serversRevoked()
        if (revoked) {
            cloud.drop(ToolOption.LEAD)
            coverage.setAll(MCP, Coverage.OFF)
        }
        return Result(pick(request, if (revoked) phone else phone + known, cloud), coverage)
    }

    private suspend fun searchApps(request: ToolRequest, scope: SearchScope, cloud: Findings, coverage: Coverage) {
        when {
            request.onPhoneOnly -> coverage.setAll(COMPOSIO, Coverage.NOT_ASKED)
            !scope.composioLive() -> coverage.setAll(COMPOSIO, Coverage.OFF)
            else -> bounded(composioMs, scope.composio::cancel) { askComposio(request, scope, cloud, coverage) }
                ?.let { coverage.setMissing(COMPOSIO, it) }
        }
    }

    private suspend fun searchRegistry(request: ToolRequest, scope: SearchScope, open: List<Int>, cloud: Findings,
        coverage: Coverage) {
        when {
            request.onPhoneOnly -> coverage.setAll(REGISTRY, Coverage.NOT_ASKED)
            open.isEmpty() -> coverage.setAll(REGISTRY, Coverage.NOT_NEEDED)
            !scope.serversLive() -> coverage.setAll(REGISTRY, Coverage.OFF)
            else -> bounded(registryMs, scope::cancelServers) { askRegistry(request, scope, open, cloud, coverage) }
                ?.let { coverage.setMissing(REGISTRY, it) }
        }
    }

    private fun pick(request: ToolRequest, local: List<ToolOption>, cloud: Findings) =
        request.steps.mapIndexed { i, step ->
            picker.order(step.need + " " + step.topic, local + cloud.of(i), (i + 1) in request.feeding)
        }

    private fun askComposio(request: ToolRequest, scope: SearchScope, into: Findings, coverage: Coverage) {
        // The search still helps without the app list, but then nothing it returns is called connected.
        val catalog = runCatching { ports.composioCatalog(scope) }.onFailure {
            rethrowStop(it)
            scope.composio.requireLive()
        }.getOrNull()
        val state = if (catalog == null) Coverage.NO_CATALOG else Coverage.SEARCHED
        request.steps.forEachIndexed { i, step ->
            scope.composio.requireLive()
            into.add(i, ToolSources.composio(ports.composioSearch(scope, step.need), catalog))
            coverage.set(i, COMPOSIO, state)
        }
    }

    private fun askRegistry(request: ToolRequest, scope: SearchScope, open: List<Int>, into: Findings,
        coverage: Coverage) {
        val known = ports.knownUrls()
        request.steps.forEachIndexed { i, step ->
            // The registry matches names, not meaning, so it is asked for the topic word only.
            val state = when {
                i !in open -> Coverage.NOT_NEEDED
                step.topic.length < MIN_TOPIC -> Coverage.NO_TOPIC
                !scope.serversLive() -> throw McpFailure(Coverage.OFF)
                else -> ports.registrySearch(scope, step.topic).let { page ->
                    into.add(i, ToolSources.leads(page.candidates, known))
                    if (page.more) Coverage.MORE else Coverage.SEARCHED
                }
            }
            coverage.set(i, REGISTRY, state)
        }
    }

    /**
     * null = finished; otherwise why not. When the time is up or the owner stops, [cancel] closes the connection
     * itself: a blocked network read does not notice an interrupted thread.
     */
    private suspend fun bounded(limit: Long, cancel: () -> Unit, ask: () -> Unit): String? = runCatching {
        withTimeoutOrNull(limit) {
            coroutineScope {
                var done = false
                val watch = launch(Dispatchers.IO, CoroutineStart.UNDISPATCHED) {
                    try { awaitCancellation() } finally { if (!done) cancel() }
                }
                runInterruptible(Dispatchers.IO) { ask() }
                done = true
                watch.cancel()
            }
            FINISHED
        } ?: Coverage.SLOW
    }.getOrElse {
        // A request cut off by the owner's Stop may surface as a network error: the Stop is what counts.
        coroutineContext.ensureActive()
        rethrowStop(it)
        code(it)
    }.takeIf { it != FINISHED }

    private fun read(coverage: Coverage, name: String, ask: () -> List<ToolOption>): List<ToolOption> {
        val found = runCatching(ask)
        coverage.setAll(name, found.exceptionOrNull()?.let(::code) ?: Coverage.SEARCHED)
        return found.getOrDefault(emptyList())
    }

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
        @Synchronized fun drop(kind: String) = rows.forEach { row -> row.removeAll { it.key.startsWith(kind) } }
    }

    companion object {
        const val PHONE = "phone"
        const val MCP = "known_mcp_servers"
        const val COMPOSIO = "composio"
        const val REGISTRY = "mcp_registry"
        private const val FINISHED = "FINISHED"
        private const val MIN_TOPIC = 2
        private const val COMPOSIO_MS = 25_000L
        private const val REGISTRY_MS = 12_000L
    }
}
