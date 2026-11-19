package org.ecangi.agent.hybrid

import android.content.Context
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NonIdempotentModelProvider
import org.json.JSONArray

/**
 * Deliberately manual zero-price API route. Only the documented OpenRouter
 * openrouter/free router is eligible. It never selects or retries a paid model,
 * rotates providers, or attempts a metered fallback.
 */
object ManualFreeProviderPolicy {
    fun allowed(service: CloudService): Boolean =
        service == CloudService.OPENROUTER_FREE

    fun fixedModel(service: CloudService): String {
        require(allowed(service)) { "Only the approved free router can run in free mode." }
        return "openrouter/free"
    }

    fun checkReady(context: Context, service: CloudService) {
        check(allowed(service)) { "SELECT_A_SUPPORTED_FREE_PROVIDER" }
        check(GroqKeyStore(context, service.keyStoreId).read().isNotBlank()) {
            "FREE_API_KEY_NOT_CONFIGURED"
        }
        check(FreeEconomySettings(context).available(service)) {
            "FREE_API_LIMIT_OR_COOLDOWN_REACHED"
        }
    }
}

/** No implicit provider switching, no paid fallback, no speculative retries. */
class ManualFreeCloudRouter(
    private val context: Context,
    private val service: CloudService
) : NonIdempotentModelProvider {
    override suspend fun complete(messages: JSONArray, tools: JSONArray,
                                  toolChoice: String): ModelTurn {
        ManualFreeProviderPolicy.checkReady(context, service)
        FreeEconomySettings(context).recordAttempt(service)
        return OpenAiCompatibleNativeProvider(
            key = { GroqKeyStore(context, service.keyStoreId).read() },
            service = service,
            settings = HybridSettings(context)
        ).complete(messages, tools, toolChoice)
    }
}
