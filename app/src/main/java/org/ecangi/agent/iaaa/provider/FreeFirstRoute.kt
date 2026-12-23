package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.ProviderFailure
import org.json.JSONArray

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
    class Candidate(val name: String, val ready: () -> Boolean, val provider: LLMProvider,
                    val id: String = name, val paid: Boolean = false, val dynamic: Boolean = false, val rank: Long = 1000L, val quotaGroup: String = id,
                    val fits: (JSONArray, JSONArray, String) -> Boolean = { _, _, _ -> true },
                    val authorized: () -> Boolean = ready)
    private var dynamicRoute: DynamicProviderRoute? = null
    private val attempts = kotlinx.coroutines.sync.Mutex()
    private var optedIn: Boolean? = null
    private var paidChosen = false
    private var pinned: Candidate? = null
    val selectedName: String? get() = dynamicRoute?.selectedName ?: pinned?.name
    val usingPaid: Boolean get() = paidChosen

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
        if (paidChosen && dynamicRoute == null) return null
        if (dynamicRoute != null || (pinned == null && dynamicCandidates().isNotEmpty())) {
            val route = dynamicRoute ?: DynamicProviderRoute(
                enabled, paidAllowed, { (dynamicCandidates() + candidates()).distinctBy { it.id } }, unavailable
            ).also { dynamicRoute = it }
            val result = route.attempt(messages, tools, choice, legacyPaid = paidChosen)
            paidChosen = result == null
            return result
        }
        pinned?.let {
            if (!it.ready()) throw ProviderFailure.Unavailable(unavailable())
            return it.provider.complete(messages, tools, choice).also { _ ->
                requireEnabled(); if (!it.ready()) throw ProviderFailure.Unavailable(unavailable())
            }
        }
        val available = candidates()
        var allDailyExhausted = available.isNotEmpty()
        for (candidate in available) {
            currentCoroutineContext().ensureActive()
            requireEnabled()
            if (!candidate.ready()) {
                allDailyExhausted = false
                continue
            }
            try {
                val turn = candidate.provider.complete(messages, tools, choice)
                requireEnabled()
                if (!candidate.ready()) throw ProviderFailure.Unavailable(unavailable())
                pinned = candidate
                return turn
            } catch (error: CompatibleHttpError) {
                // An error envelope inside HTTP 200/SSE is not proven unsent or uncharged.
                if (!error.definiteQuotaRejection) throw error
                if (!error.dailyQuotaExhausted) allDailyExhausted = false
            }
        }
        requireEnabled()
        if (!allDailyExhausted || !paidAllowed()) throw ProviderFailure.Unavailable(unavailable())
        paidChosen = true
        return null
    }

    private fun requireEnabled() {
        if (!enabled()) throw ProviderFailure.Unavailable(unavailable())
    }
}
