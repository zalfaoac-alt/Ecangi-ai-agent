package org.ecangi.agent.hybrid

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.CancellationException
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.local.LocalGgufProvider
import org.ecangi.agent.local.LocalModelStore
import org.json.JSONArray
import java.io.IOException

/** Network validation is advisory, not a guarantee a provider is reachable. */
object HybridNetwork {
    fun connected(context: Context): Boolean {
        return try {
            val service = context.getSystemService(ConnectivityManager::class.java)
            val current = service.activeNetwork
            val capability = if (current == null) null else service.getNetworkCapabilities(current)
            capability != null &&
                capability.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                capability.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } catch (_: Exception) { false }
    }
}

data class HybridDecision(val mode: HybridMode, val engine: HybridEngine,
                          val service: CloudService)

/**
 * Snapshot routing once per task so explicit ONLINE never unexpectedly sends
 * the same request to another provider. AUTO can recover locally only if the
 * network is actually lost while a cloud completion is in flight.
 */
object HybridBrainRouter {
    fun decide(context: Context): HybridDecision {
        val config = HybridSettings(context)
        val service = config.service()
        val keyPresent = if (config.mode() == HybridMode.OFFLINE) false else
            GroqKeyStore(context, service.keyStoreId).read().isNotBlank()
        val localPresent = LocalModelStore(context).installed() != null
        val engine = HybridPolicy.select(config.mode(), HybridNetwork.connected(context),
            keyPresent, localPresent)
        return HybridDecision(config.mode(), engine, service)
    }

    fun provider(context: Context, decision: HybridDecision): LLMProvider = when (decision.engine) {
        HybridEngine.LOCAL -> LocalGgufProvider(context)
        HybridEngine.CLOUD -> HybridCloudWithLossFallback(context, decision)
    }
}

private class HybridCloudWithLossFallback(
    private val context: Context, private val decision: HybridDecision
) : LLMProvider {
    private val cloud = OpenAiCompatibleNativeProvider(
        key = { GroqKeyStore(context, decision.service.keyStoreId).read() },
        service = decision.service,
        settings = HybridSettings(context)
    )
    override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
        return try {
            cloud.complete(messages, tools, toolChoice)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            // Never downgrade to local on auth, billing, quota or provider errors.
            // Only a genuine loss of Android's validated network permits AUTO fallback.
            if (decision.mode != HybridMode.AUTO || HybridNetwork.connected(context) ||
                LocalModelStore(context).installed() == null) throw e
            LocalGgufProvider(context).complete(messages, JSONArray(), "none")
        }
    }
}
