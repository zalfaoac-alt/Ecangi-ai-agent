package org.ecangi.agent.hybrid

import android.content.Context
import kotlinx.coroutines.CancellationException
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.local.LocalGgufProvider
import org.ecangi.agent.local.LocalModelStore
import org.json.JSONArray
import java.io.IOException

/**
 * A single user task may try different owner-enabled FREE plans. It never
 * tries DeepSeek/OpenAI paid APIs or swaps an eligible model for a paid ID.
 * Cooldowns and OpenRouter's conservative daily quota are enforced locally.
 */
class FreeCloudRouter(
    private val context: Context,
    private val candidates: List<CloudService>,
    private val allowLocalFallback: Boolean = true
) : LLMProvider {
    override suspend fun complete(messages: JSONArray, tools: JSONArray,
                                  toolChoice: String): ModelTurn {
        val config = FreeEconomySettings(context)
        val settings = HybridSettings(context)
        val failures = mutableListOf<String>()
        // No provider is attempted twice in this round. Avoid API-key leakage in logs.
        for (service in candidates.distinct()) {
            if (!FreeEconomyPolicy.maySendAutomatically(service, config.enabled(service)) ||
                !config.available(service)) continue
            try {
                config.recordAttempt(service)
                val client = OpenAiCompatibleNativeProvider(
                    key = { GroqKeyStore(context, service.keyStoreId).read() },
                    service = service, settings = settings)
                val result = client.complete(messages, tools, toolChoice)
                return result
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val code = Regex("HTTP\\s+(\\d{3})").find(e.message.orEmpty())
                    ?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                // 429/5xx/invalid tool support -> try next known no-charge provider.
                // Never automatically retry same provider or change to a paid model.
                config.block(service, code)
                failures.add(service.name + ":" + if (code > 0) "HTTP " + code
                    else e.javaClass.simpleName)
            }
        }
        if (allowLocalFallback && LocalModelStore(context).installed() != null) {
            try {
                // Local model is created only AFTER cloud alternatives fail.
                // Local inference declares no tools and incurs no cloud API calls.
                return LocalGgufProvider(context).complete(messages, JSONArray(), "none")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { failures.add("LOCAL:" + e.javaClass.simpleName) }
        }
        throw NoFreeCapacityException(if (failures.isEmpty())
            "No owner-authorized free provider is currently available and no usable GGUF fallback."
        else "Free routes attempted: " + failures.joinToString(", "))
    }
}
