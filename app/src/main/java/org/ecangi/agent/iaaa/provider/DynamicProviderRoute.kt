package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.ProviderFailure
import org.json.JSONArray

/** Distinguishes a proven pre-wire failure from one that may already have consumed a request. */
internal class ProviderNotDispatched : ProviderFailure.Unavailable("Provider could not be reached before dispatch.")

/**
 * A model handoff never replays the preceding turn or executes a tool. When a prior tool result
 * is present, the replacement may finish using its exact original history, but must not propose
 * new external effects: the executor has no universal idempotency contract for arbitrary tools.
 * The owner can authorize a new task after reviewing those results.
 */
internal class DynamicProviderRoute(
    private val enabled: () -> Boolean,
    private val paidAllowed: () -> Boolean,
    private val candidates: () -> List<FreeFirstRoute.Candidate>,
    private val unavailable: () -> String
) {
    @Volatile private var selected: FreeFirstRoute.Candidate? = null
    private val serial = Mutex()
    private val rejected = LinkedHashSet<String>()
    private val exhaustedGroups = LinkedHashSet<String>()
    private var effectFence = false
    private var mayEscalateToPaid = true
    val selectedName get() = selected?.name

    fun pinnedProvider(): LLMProvider? = selected?.let { prior ->
        object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
                serial.withLock {
                    if (selected?.id != prior.id) throw ProviderFailure.Unavailable(unavailable())
                    complete(prior, messages, tools, toolChoice)
                }
        }
    }

    suspend fun attempt(messages: JSONArray, tools: JSONArray, choice: String): ModelTurn? =
        serial.withLock { attemptLocked(messages, tools, choice) }

    private suspend fun attemptLocked(messages: JSONArray, tools: JSONArray, choice: String): ModelTurn? {
        ensureEnabled()
        val previous = selected
        if (previous == null && hasToolHistory(messages)) effectFence = true
        if (previous != null) {
            // A current profile that was revoked is not an outage or an authorization to switch.
            if (!previous.ready()) throw ProviderFailure.Unavailable(unavailable())
            // Prefer free again at the next safe model boundary, without reviving failed candidates.
            val freeReturned = previous.paid && !effectFence && !hasToolHistory(messages) &&
                candidates().any { !it.paid && it.id !in rejected && it.quotaGroup !in exhaustedGroups && it.ready() && it.fits(messages, tools, choice) }
            if (freeReturned) selected = null
            else if (!previous.fits(messages, tools, choice)) {
                rejected += previous.id
                selected = null
            } else {
                try { return complete(previous, messages, tools, choice) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { rejectOrThrow(previous, e) }
            }
            if (hasToolHistory(messages)) effectFence = true
        }
        val pool = candidates().filterNot { it.id in rejected || (!it.paid && it.quotaGroup in exhaustedGroups) }.sortedWith(compareBy<FreeFirstRoute.Candidate> { it.paid }.thenBy { it.rank })
        // No unbounded retry: each candidate may be tried only once after a proven failure.
        for (candidate in pool) {
            ensureEnabled()
            if (!candidate.ready() || candidate.id in rejected || (!candidate.paid && candidate.quotaGroup in exhaustedGroups) || !candidate.fits(messages,
                if (effectFence) JSONArray() else tools, if (effectFence) "none" else choice)) continue
            if (candidate.paid && !mayEscalateToPaid) continue
            try {
                return complete(candidate, messages, tools, choice).also { selected = candidate }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { rejectOrThrow(candidate, e) }
        }
        ensureEnabled()
        // Legacy paid primary approval cannot be repurposed for the dynamic pool.
        // It may be used if free options are genuinely exhausted and no prior effects need fencing.
        if (mayEscalateToPaid && paidAllowed() && !effectFence && candidates().any { !it.paid }) return null
        throw ProviderFailure.Unavailable(unavailable())
    }

    private suspend fun complete(candidate: FreeFirstRoute.Candidate, messages: JSONArray,
                                 tools: JSONArray, choice: String): ModelTurn {
        ensureEnabled()
        if (!candidate.ready()) throw ProviderFailure.Unavailable(unavailable())
        val result = candidate.provider.complete(messages, if (effectFence) JSONArray() else tools,
            if (effectFence) "none" else choice)
        ensureEnabled()
        if (!candidate.ready()) throw ProviderFailure.Unavailable(unavailable())
        if (effectFence && result.toolCalls.isNotEmpty())
            throw ProviderFailure.Unavailable("Provider handoff cannot repeat or add an external action.")
        return result
    }

    private fun rejectOrThrow(candidate: FreeFirstRoute.Candidate, e: Exception) {
        when {
            e is ProviderNotDispatched -> Unit
            e is CompatibleHttpError && e.definiteQuotaRejection -> {
                if (!e.dailyQuotaExhausted) mayEscalateToPaid = false
                else if (!candidate.paid) exhaustedGroups += candidate.quotaGroup
            }
            e is CompatibleHttpError && e.definiteRejected -> Unit
            e is ProviderFailure.Unavailable -> throw e
            else -> throw ProviderFailure.Unavailable("Provider request outcome is uncertain; no automatic retry or switch.")
        }
        rejected += candidate.id
        selected = null
    }

    private suspend fun ensureEnabled() {
        currentCoroutineContext().ensureActive()
        if (!enabled()) throw ProviderFailure.Unavailable(unavailable())
    }

    internal companion object {
        fun hasToolHistory(messages: JSONArray): Boolean = (0 until messages.length()).any { i ->
            val message = messages.optJSONObject(i)
            message?.optString("role") == "tool" || (message?.optJSONArray("tool_calls")?.length() ?: 0) > 0
        }
    }
}
