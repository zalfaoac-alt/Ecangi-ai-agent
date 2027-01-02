package org.ecangi.agent.iaaa.cite

import kotlinx.coroutines.CancellationException
import org.ecangi.agent.iaaa.GeminiFallbackProvider
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ask
import org.json.JSONArray

/**
 * A provider that only watches another one; what it stands for stays reachable, so that a rule about it still holds.
 */
interface WatchedProvider : LLMProvider { val watched: LLMProvider }

/**
 * Who checks an answer. The check is always a separate conversation that sees the answer and the evidence, never how it
 * was written. When the owner has a second service and allowed it to see everything, that one checks, because a mind is
 * lenient with its own words; otherwise, or when it cannot answer, the service that wrote. Nothing goes to a company
 * that he did not allow.
 */
internal object JudgeRoute {
    private tailrec fun inside(provider: LLMProvider): LLMProvider =
        if (provider is WatchedProvider) inside(provider.watched) else provider

    /** The service that answers him, without those that only stand in for it. */
    fun own(provider: LLMProvider): LLMProvider = (inside(provider) as? GeminiFallbackProvider)?.primary ?: provider

    suspend fun ask(provider: LLMProvider, messages: JSONArray): String? {
        val second = (inside(provider) as? GeminiFallbackProvider)?.independent()
        val r = second?.let { answer(it, messages) } ?: answer(own(provider), messages)
        println("FREE EXAM ASK " + messages.optJSONObject(0)?.optString("content").orEmpty().take(60) + " => " + r.orEmpty().replace("\n", " ").take(420))
        return r
    }

    private suspend fun answer(provider: LLMProvider, messages: JSONArray): String? =
        try { provider.ask(messages).takeIf { it.finishReason != "length" }?.content?.takeIf(String::isNotBlank) }
        catch (e: CancellationException) { throw e } catch (_: Exception) { null }
}
