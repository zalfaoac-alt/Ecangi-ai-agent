package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.ProviderFailure
import org.json.JSONArray
import java.io.IOException

/** One chat run. Only a definite rejected quota request may advance to a different provider.
 * A successful turn pins the model for the rest of the run, including any tools it invokes.
 */
internal class FreeFirstRoute(
    private val enabled: () -> Boolean,
    private val paidAllowed: () -> Boolean,
    private val candidates: () -> List<Candidate>,
    private val unavailable: () -> String,
    private val dynamicCandidates: () -> List<Candidate> = { emptyList() }
) {
    data class Routing(val id: String, val paid: Boolean = false, val dynamic: Boolean = false,
                       val rank: Long = 1000L, val quotaGroup: String = id)

    class Candidate(val name: String, val ready: () -> Boolean, val provider: LLMProvider,
                    val routing: Routing = Routing(name),
                    val fits: (JSONArray, JSONArray, String) -> Boolean = { _, _, _ -> true },
                    val authorized: () -> Boolean = ready) {
        val id get() = routing.id
        val paid get() = routing.paid
        val dynamic get() = routing.dynamic
        val rank get() = routing.rank
        val quotaGroup get() = routing.quotaGroup
    }
    private var dynamicRoute: DynamicProviderRoute? = null
    private val attempts = kotlinx.coroutines.sync.Mutex()
    private var optedIn: Boolean? = null
    private var paidChosen = false
    private var paidFailed = false
    private var pinned: Candidate? = null
    val selectedName: String? get() = dynamicRoute?.selectedName ?: pinned?.name
    val usingPaid: Boolean get() = paidChosen

    /** His paid primary could not answer: a free one may take over, also in the middle of a task. */
    fun paidCouldNotAnswer() { paidFailed = true }

    /** Review the same pinned model rather than quietly calling the metered primary. */
    fun pinnedProvider(): LLMProvider? = dynamicRoute?.pinnedProvider() ?: pinned?.let { candidate ->
        object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                requireEnabled()
                if (!candidate.ready()) throw ProviderFailure.Unavailable(unavailable())
                return candidate.provider.complete(messages, tools, toolChoice).also {
                    requireEnabled(); if (!candidate.ready()) throw ProviderFailure.Unavailable(unavailable())
                }
            }
        }
    }

    suspend fun attempt(messages: JSONArray, tools: JSONArray, choice: String): ModelTurn? =
        attempts.withLock { attemptLocked(messages, tools, choice) }

    private suspend fun attemptLocked(messages: JSONArray, tools: JSONArray, choice: String): ModelTurn? {
        currentCoroutineContext().ensureActive()
        val usingFree = optedIn ?: enabled().also { optedIn = it }
        if (!usingFree) return null
        requireEnabled()
        if (paidChosen && !paidAllowed()) throw ProviderFailure.Unavailable(unavailable())
        return if (paidChosen && dynamicRoute == null) null
        else if (dynamicRoute != null || (pinned == null && dynamicCandidates().isNotEmpty())) {
            val route = dynamicRoute ?: DynamicProviderRoute(
                enabled, paidAllowed, { (dynamicCandidates() + candidates()).distinctBy { it.id } }, unavailable
            ).also { dynamicRoute = it }
            val result = route.attempt(messages, tools, choice, legacyPaid = paidChosen, paidFailed = paidFailed)
            paidChosen = result == null
            paidFailed = false
            result
        } else attemptLegacy(messages, tools, choice)
    }

    private suspend fun attemptLegacy(messages: JSONArray, tools: JSONArray, choice: String): ModelTurn? =
        if (pinned == null) chooseLegacy(messages, tools, choice)
        else try { completePinned(checkNotNull(pinned), messages, tools, choice) } catch (e: IOException) {
            // Owner's decision of 25 December 2026: when the free service is down his paid primary goes on, unless
            // something was already changed that it could repeat.
            val repeats = DynamicProviderRoute.hasToolHistory(messages) &&
                currentCoroutineContext()[HandoffReadScope]?.changedNothing(messages) != true
            if (!down(e) || repeats || !paidAllowed()) throw e
            paidChosen = true
            null
        }

    /** The service gave no answer at all; not a refusal, a quota, an error inside a reply or a lost network. */
    private fun down(e: IOException): Boolean = when (e) {
        is CompatibleHttpError -> e.serviceDown
        is ProviderNotDispatched -> true
        is PhoneOffline, is ProviderFailure.Unavailable -> false
        else -> true
    }

    private suspend fun chooseLegacy(messages: JSONArray, tools: JSONArray, choice: String): ModelTurn? {
        val available = candidates()
        var allDailyExhausted = available.isNotEmpty()
        var lastDown: IOException? = null
        for (candidate in available) {
            currentCoroutineContext().ensureActive()
            requireEnabled()
            if (!candidate.ready()) {
                allDailyExhausted = false
                continue
            }
            try {
                val turn = candidate.provider.complete(messages, tools, choice)
                assertReady(candidate)
                pinned = candidate
                return turn
            } catch (error: IOException) {
                // An error envelope inside HTTP 200/SSE is not proven unsent or uncharged.
                val quota = (error as? CompatibleHttpError)?.takeIf { it.definiteQuotaRejection }
                if (quota == null && !down(error)) throw error
                if (quota == null) lastDown = error
                else if (!quota.dailyQuotaExhausted) allDailyExhausted = false
            }
        }
        requireEnabled()
        if (!allDailyExhausted || !paidAllowed()) throw lastDown ?: ProviderFailure.Unavailable(unavailable())
        paidChosen = true
        return null
    }

    private suspend fun completePinned(candidate: Candidate, messages: JSONArray, tools: JSONArray,
                                       choice: String): ModelTurn {
        if (!candidate.ready()) throw ProviderFailure.Unavailable(unavailable())
        return candidate.provider.complete(messages, tools, choice).also { assertReady(candidate) }
    }

    private fun assertReady(candidate: Candidate) {
        requireEnabled()
        if (!candidate.ready()) throw ProviderFailure.Unavailable(unavailable())
    }

    private fun requireEnabled() {
        if (!enabled()) throw ProviderFailure.Unavailable(unavailable())
    }
}
