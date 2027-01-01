package org.ecangi.agent.iaaa.provider

import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.ProviderFailure
import org.json.JSONArray

/**
 * One message under "Auto", the owner's decision of 25 December 2026: his paid primary is the base, and a free service
 * goes on when it is out of order, out of balance or at its budget. [candidates] are free services only; the handoff
 * itself, with its fence for what was already changed, is the one of [DynamicProviderRoute].
 */
internal class PaidFirstRoute(private val enabled: () -> Boolean,
                              private val candidates: () -> List<FreeFirstRoute.Candidate>,
                              private val unavailable: () -> String, private val rest: PrimaryRest = PrimaryRest()) {
    private val free = DynamicProviderRoute(enabled, { true }, candidates, unavailable)
    private var tried = false
    val selectedName: String? get() = free.selectedName

    /** A free service is there to be asked. */
    fun canGoOn(): Boolean = enabled() && candidates().any { it.ready() }

    fun pinnedProvider(): LLMProvider? = free.pinnedProvider()

    /**
     * Null: his paid primary is to be asked. A free service that took over finishes the task as long as it can; after
     * an outage the next messages begin with a free one.
     */
    suspend fun attempt(messages: JSONArray, tools: JSONArray, choice: String): ModelTurn? = when {
        free.selectedName != null -> {
            if (!enabled()) throw ProviderFailure.Unavailable(unavailable())
            free.attempt(messages, tools, choice)
        }
        !tried && rest.active -> goOn(messages, tools, choice)
        else -> null
    }

    /**
     * His paid primary could not answer. Null when no free service can either: then its own error is told. A refusal, a
     * withdrawn permission or an uncertain change is no outage: it ends the message as it is.
     */
    suspend fun takeOver(messages: JSONArray, tools: JSONArray, choice: String, outage: Boolean): ModelTurn? {
        if (outage) rest.begin()
        return goOn(messages, tools, choice)
    }

    fun paidAnswered() = rest.over()

    private suspend fun goOn(messages: JSONArray, tools: JSONArray, choice: String): ModelTurn? {
        tried = true
        return try {
            free.attempt(messages, tools, choice, legacyPaid = true, paidFailed = true)
        } catch (_: PhoneOffline) {
            null
        }
    }
}
