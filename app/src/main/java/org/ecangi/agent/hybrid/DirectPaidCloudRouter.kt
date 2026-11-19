package org.ecangi.agent.hybrid

import android.content.Context
import kotlinx.coroutines.CancellationException
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.NonIdempotentModelProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.json.JSONArray

/**
 * Selected paid provider ONLY. No free-tier probing, local GGUF checks,
 * provider rotations or speculative retries that might create duplicate billing.
 */
class DirectPaidCloudRouter(
    private val context: Context,
    private val service: CloudService
) : NonIdempotentModelProvider {
    override suspend fun complete(messages: JSONArray, tools: JSONArray,
                                  toolChoice: String): ModelTurn {
        val settings = MeteredCloudSettings(context)
        settings.recordAttempt(service)
        return try {
            OpenAiCompatibleNativeProvider(
                key = { GroqKeyStore(context, service.keyStoreId).read() },
                service = service, settings = HybridSettings(context)
            ).complete(messages, tools, toolChoice)
        } catch (e: CancellationException) { throw e }
        // No second billable request is attempted on uncertainty/timeouts.
    }
}
