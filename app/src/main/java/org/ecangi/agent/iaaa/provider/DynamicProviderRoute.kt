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

private const val DAILY_HOLD_MILLIS = 900_000L
private const val NANOS_PER_MILLI = 1_000_000L
private const val TRANSIENT_HOLD_MILLIS = 60_000L

/** Distinguishes a proven pre-wire failure from one that may already have consumed a request. */
internal class ProviderNotDispatched : ProviderFailure.Unavailable("Provider could not be reached before dispatch.")

/**
 * A model handoff preserves exact history. The trusted native executor may authorize new
 * idempotent reads after verified prior execution; without that proof all tools stay fenced.
 * Model proposals never grant external-effect authorization, and completed effects are not replayed.
 */
internal class DynamicProviderRoute(
    private val enabled: () -> Boolean,
    private val paidAllowed: () -> Boolean,
    private val candidates: () -> List<FreeFirstRoute.Candidate>,
    private val unavailable: () -> String,
    private val monotonicMillis: () -> Long = { System.nanoTime() / NANOS_PER_MILLI }
) {
    @Volatile private var selected: FreeFirstRoute.Candidate? = null
    private val serial = Mutex()
    private class CandidateHolds(private val monotonicMillis: () -> Long) {
        private data class Hold(val until: Long, val candidate: FreeFirstRoute.Candidate,
                                val observedUnavailable: Boolean, val preventsPaid: Boolean)
        private val rejected = LinkedHashMap<String, Hold>()
        private val exhaustedGroups = LinkedHashMap<String, Hold>()

        private fun active(hold: Hold): Boolean = hold.until == Long.MAX_VALUE ||
            (monotonicMillis() < hold.until && !(hold.observedUnavailable && hold.candidate.ready()))

        fun refresh() {
            rejected.entries.removeAll { !active(it.value) }
            exhaustedGroups.entries.removeAll { !active(it.value) }
        }

        fun blocked(candidate: FreeFirstRoute.Candidate): Boolean =
            candidate.id in rejected || (!candidate.paid && candidate.quotaGroup in exhaustedGroups)

        fun mayEscalateToPaid() = rejected.values.none { it.preventsPaid }

        fun hold(candidate: FreeFirstRoute.Candidate, daily: Boolean, permanent: Boolean, preventsPaid: Boolean) {
            val duration = if (daily) DAILY_HOLD_MILLIS else TRANSIENT_HOLD_MILLIS
            val hold = Hold(if (permanent) Long.MAX_VALUE else monotonicMillis() + duration,
                candidate, !candidate.ready(), preventsPaid)
            rejected[candidate.id] = hold
            if (daily && !candidate.paid) exhaustedGroups[candidate.quotaGroup] = hold
        }
    }
    private val holds = CandidateHolds(monotonicMillis)
    private val boundary = DispatchBoundary(enabled, unavailable)
    val selectedName get() = selected?.name

    fun pinnedProvider(): LLMProvider? = selected?.let { prior ->
        object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
                serial.withLock {
                    if (selected?.id != prior.id) throw ProviderFailure.Unavailable(unavailable())
                    boundary.complete(prior, messages, tools, toolChoice)
                }
        }
    }

    suspend fun attempt(messages: JSONArray, tools: JSONArray, choice: String, legacyPaid: Boolean =
        false): ModelTurn? =
        serial.withLock { attemptLocked(messages, tools, choice, legacyPaid) }

    private suspend fun attemptLocked(messages: JSONArray, tools: JSONArray, choice: String,
        legacyPaid: Boolean): ModelTurn? {
        boundary.ensureEnabled()
        holds.refresh()
        val previous = attemptSelected(messages, tools, choice)
        return previous ?: attemptPool(messages, tools, choice, legacyPaid)
    }

    private suspend fun attemptSelected(messages: JSONArray, tools: JSONArray, choice: String): ModelTurn? {
        val previous = selected
        if (previous == null && hasToolHistory(messages)) boundary.effectFence = true
        if (previous != null) {
            // A current profile that was revoked is not an outage or an authorization to switch.
            if (!previous.authorized()) throw ProviderFailure.Unavailable(unavailable())
            // Prefer free again at the next safe model boundary, without reviving failed candidates.
            val safeBoundary = !hasToolHistory(messages) || currentCoroutineContext()[HandoffReadScope]?.valid(
                messages) == true
            val freeReturned = previous.paid && safeBoundary && availableFree(messages, tools, choice)
            if (freeReturned) selected = null
            else if (!previous.ready() || !previous.fits(messages, tools, choice)) selected = null else {
                val result = tryComplete(previous, messages, tools, choice)
                if (result != null) return result
            }
            if (hasToolHistory(messages)) boundary.effectFence = true
        }
        return null
    }

    private fun availableFree(messages: JSONArray, tools: JSONArray, choice: String): Boolean =
        candidates().any { !it.paid && !holds.blocked(it) && it.ready() && it.fits(messages, tools, choice) }

    private suspend fun attemptPool(messages: JSONArray, tools: JSONArray, choice: String,
                                    legacyPaid: Boolean): ModelTurn? {
        val pool = candidates().filterNot { holds.blocked(it) || (legacyPaid && it.paid) }.sortedWith(
            compareBy<FreeFirstRoute.Candidate> { it.paid }.thenBy { it.rank })
        // No unbounded retry: each candidate may be tried only once after a proven failure.
        val handoffTools = boundary.offeredTools(messages, tools, choice)
        val handoffChoice = if (boundary.effectFence && handoffTools.length() == 0) "none" else choice
        for (candidate in pool) {
            boundary.ensureEnabled()
            val ready = candidate.ready() && !holds.blocked(candidate) && candidate.fits(messages, handoffTools,
                handoffChoice)
            if (ready && (!candidate.paid || holds.mayEscalateToPaid())) {
                val result = tryComplete(candidate, messages, tools, choice)
                if (result != null) return result.also { selected = candidate }
            }
        }
        boundary.ensureEnabled()
        // Legacy paid primary approval cannot be repurposed for the dynamic pool.
        // It may be used if free options are genuinely exhausted and no prior effects need fencing.
        return paidFallback(legacyPaid)
    }

    private fun paidFallback(legacyPaid: Boolean): ModelTurn? {
        if (legacyPaid && holds.mayEscalateToPaid() && paidAllowed()) return null
        val safePaid = holds.mayEscalateToPaid() && paidAllowed() && !boundary.effectFence
        if (safePaid && candidates().any { !it.paid }) return null
        throw ProviderFailure.Unavailable(unavailable())
    }

    private suspend fun tryComplete(candidate: FreeFirstRoute.Candidate, messages: JSONArray,
                                    tools: JSONArray, choice: String): ModelTurn? =
        runCatching { boundary.complete(candidate, messages, tools, choice) }.getOrElse { failure ->
            when (failure) {
                is CancellationException -> throw failure
                is Exception -> { rejectOrThrow(candidate, failure); null }
                else -> throw failure
            }
        }

    private fun rejectOrThrow(candidate: FreeFirstRoute.Candidate, e: Exception) {
        val http = e as? CompatibleHttpError
        val temporaryQuota = http?.definiteQuotaRejection == true && !http.dailyQuotaExhausted
        val daily = http?.definiteQuotaRejection == true && http.dailyQuotaExhausted
        val permanent = http?.definiteRejected == true
        // A zero-price service that is out of order ends nothing: the next free one is asked, but never a paid one.
        val freeDown = !candidate.paid && http?.serviceDown == true
        when {
            e is ProviderNotDispatched || temporaryQuota || daily || permanent || freeDown -> Unit
            e is ProviderFailure.Unavailable -> throw e
            else -> throw ProviderFailure.Unavailable(
                "Provider request outcome is uncertain; no automatic retry or switch.")
        }
        holds.hold(candidate, daily, permanent, preventsPaid = temporaryQuota || freeDown)
        selected = null
    }

    private class DispatchBoundary(private val enabled: () -> Boolean, private val unavailable: () -> String) {
        var effectFence = false
        suspend fun complete(candidate: FreeFirstRoute.Candidate, messages: JSONArray,
                                     tools: JSONArray, choice: String): ModelTurn {
            ensureEnabled()
            checkCandidate(candidate.ready())
            val offered = offeredTools(messages, tools, choice)
            val result = candidate.provider.complete(messages, offered, if (effectFence && offered.length(
                ) == 0) "none" else choice)
            ensureEnabled()
            checkCandidate(candidate.authorized())
            if (effectFence && result.toolCalls.isNotEmpty() &&
                currentCoroutineContext()[HandoffReadScope]?.accepts(messages, offered, result.toolCalls) != true)
                throw ProviderFailure.Unavailable("Provider handoff cannot repeat or add an external action.")
            return result
        }

        private fun checkCandidate(available: Boolean) {
            if (!available) throw ProviderFailure.Unavailable(unavailable())
        }

        suspend fun offeredTools(messages: JSONArray, tools: JSONArray, choice: String): JSONArray =
            if (!effectFence) tools else if (choice == "none") JSONArray()
            else currentCoroutineContext()[HandoffReadScope]?.tools(messages, tools) ?: JSONArray()

        suspend fun ensureEnabled() {
            currentCoroutineContext().ensureActive()
            if (!enabled()) throw ProviderFailure.Unavailable(unavailable())
        }

    }

    internal companion object {
        fun hasToolHistory(messages: JSONArray): Boolean = (0 until messages.length()).any { i ->
            val message = messages.optJSONObject(i)
            message?.optString("role") == "tool" || (message?.optJSONArray("tool_calls")?.length() ?: 0) > 0
        }
    }
}
