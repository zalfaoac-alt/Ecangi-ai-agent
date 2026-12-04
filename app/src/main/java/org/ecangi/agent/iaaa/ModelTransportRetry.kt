package org.ecangi.agent.iaaa

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.ProviderErrors.Kind
import org.json.JSONArray
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

object ModelTransportRetry {
    /** Mobile DNS and connection failures often clear within seconds, so they get longer waits. */
    val NETWORK_DELAYS = listOf(1_000L, 3_000L, 6_000L)
    const val MAX_RETRIES = 3
    private val SHORT_DELAYS = listOf(350L, 700L)
    private val slowNetwork = setOf(Kind.DNS, Kind.CONNECTION, Kind.TIMEOUT, Kind.SERVER)

    /** One attempt counter per coroutine request, never a count shared by unrelated model calls. */
    internal class Attempt(val retries: Int) : AbstractCoroutineContextElement(Attempt) {
        companion object Key : CoroutineContext.Key<Attempt>
    }

    fun isNetwork(error: Throwable): Boolean = ProviderErrors.classify(error).kind in slowNetwork

    suspend fun complete(provider: LLMProvider, messages: JSONArray, definitions: JSONArray, choice: String,
                         networkDelays: List<Long> = NETWORK_DELAYS): ModelTurn {
        var retries = 0
        while (true) {
            try {
                return withContext(Attempt(retries)) { provider.complete(messages, definitions, choice) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val delays = when (ProviderErrors.classify(e).kind) {
                    in slowNetwork -> networkDelays
                    Kind.TRANSPORT -> SHORT_DELAYS
                    else -> throw e
                }
                if (retries >= MAX_RETRIES || retries >= delays.size) throw e
                delay(delays[retries++])
            }
        }
    }
}
