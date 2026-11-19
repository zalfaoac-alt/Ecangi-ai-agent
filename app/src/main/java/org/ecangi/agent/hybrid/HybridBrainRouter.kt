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

data class HybridDecision(
    val mode: HybridMode,
    val engine: HybridEngine,
    val service: CloudService,
    val noChargeProviders: List<CloudService> = emptyList()
)

/**
 * A payment-capable API key never authorizes API expenditure. In AUTO and
 * ONLINE, only owner-attested zero-charge services may be called.
 *
 * OFFLINE is fully isolated. LOCAL is initialized lazily when chosen.
 * If no free cloud routes are ready, AUTO chooses installed local GGUF;
 * ONLINE returns a no-spend recommendation instead of starting billing.
 */
object HybridBrainRouter {
    fun decide(context: Context): HybridDecision {
        val settings = HybridSettings(context)
        val mode = settings.mode()
        val selected = settings.service()
        if (mode == HybridMode.OFFLINE) {
            check(LocalModelStore(context).installed() != null) {
                "LOCAL_GGUF_NOT_INSTALLED"
            }
            return HybridDecision(mode, HybridEngine.LOCAL, selected)
        }
        val online = HybridNetwork.connected(context)
        val free = FreeEconomySettings(context).candidates(selected, online)
        if (free.isNotEmpty()) {
            return HybridDecision(mode, HybridEngine.CLOUD, free.first(), free)
        }
        if (mode == HybridMode.AUTO && LocalModelStore(context).installed() != null) {
            return HybridDecision(mode, HybridEngine.LOCAL, selected)
        }
        throw NoFreeCapacityException(
            if (!online) "No validated internet connection or local GGUF installed."
            else "Configure a free plan in Settings or import GGUF. " +
                "No paid API was automatically contacted.")
    }

    fun provider(context: Context, decision: HybridDecision): LLMProvider =
        when (decision.engine) {
            HybridEngine.LOCAL -> LocalGgufProvider(context)
            HybridEngine.CLOUD -> FreeCloudRouter(
                context, decision.noChargeProviders,
                allowLocalFallback = decision.mode == HybridMode.AUTO)
        }
}
