package org.ecangi.agent.hybrid

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.ecangi.agent.iaaa.LLMProvider

/** Validated connectivity does not guarantee a particular API will respond. */
object HybridNetwork {
    fun connected(context: Context): Boolean = try {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val active = cm.activeNetwork
        val caps = if (active == null) null else cm.getNetworkCapabilities(active)
        caps != null &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    } catch (_: Exception) { false }
}

data class HybridDecision(
    val mode: HybridMode,
    val engine: HybridEngine,
    val service: CloudService,
    val noChargeProviders: List<CloudService> = emptyList()
)

/** Owner-selected cloud routing. Manual free mode never escalates to paid accounts. */
object HybridBrainRouter {
    fun decide(context: Context): HybridDecision {
        val service = HybridSettings(context).service()
        if (ManualFreeProviderPolicy.allowed(service)) {
            ManualFreeProviderPolicy.checkReady(context, service)
        } else {
            MeteredCloudSettings(context).checkReady(service)
        }
        check(HybridNetwork.connected(context)) { "CLOUD_NETWORK_UNAVAILABLE" }
        return HybridDecision(HybridMode.ONLINE, HybridEngine.CLOUD, service)
    }

    fun provider(context: Context, decision: HybridDecision): LLMProvider {
        check(decision.engine == HybridEngine.CLOUD)
        return if (ManualFreeProviderPolicy.allowed(decision.service))
            ManualFreeCloudRouter(context, decision.service)
        else DirectPaidCloudRouter(context, decision.service)
    }
}
