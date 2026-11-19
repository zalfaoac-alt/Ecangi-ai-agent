package org.ecangi.agent.hybrid

import android.content.Context
import org.ecangi.agent.GroqKeyStore
import java.net.URI

/** Owner-controlled persisted preferences, never API secrets. */
enum class HybridMode { AUTO, ONLINE, OFFLINE }
enum class CloudService(val keyStoreId: String, val defaultModel: String, val baseUrl: String) {
    GEMINI("gemini", "gemini-3.5-flash-lite", "https://generativelanguage.googleapis.com/v1beta/openai"),
    DEEPSEEK("deepseek", "deepseek-flash", "https://api.deepseek.com/v1"),
    OPENAI("openai", "gpt-4.1-mini", "https://api.openai.com/v1"),
    OPENROUTER_FREE("openrouter", "openrouter/free", "https://openrouter.ai/api/v1"),
    GROQ_FREE("groq", "openai/gpt-oss-120b", "https://api.groq.com/openai/v1")
}
enum class HybridEngine { CLOUD, LOCAL }

object HybridPolicy {
    /**
     * AUTO routes to the selected cloud service only when it has a key and
     * validated internet. Otherwise it requires a locally installed GGUF.
     * ONLINE never silently switches providers or falls back to local.
     */
    fun select(mode: HybridMode, online: Boolean, keyPresent: Boolean,
               modelPresent: Boolean): HybridEngine = when (mode) {
        HybridMode.OFFLINE -> {
            check(modelPresent) { "LOCAL_GGUF_NOT_INSTALLED" }
            HybridEngine.LOCAL
        }
        HybridMode.ONLINE -> {
            check(keyPresent) { "CLOUD_API_KEY_NOT_CONFIGURED" }
            check(online) { "CLOUD_NETWORK_UNAVAILABLE" }
            HybridEngine.CLOUD
        }
        HybridMode.AUTO -> {
            if (online && keyPresent) HybridEngine.CLOUD
            else {
                check(modelPresent) {
                    if (!keyPresent) "NO_CLOUD_KEY_OR_LOCAL_MODEL"
                    else "NETWORK_OFFLINE_AND_NO_LOCAL_MODEL"
                }
                HybridEngine.LOCAL
            }
        }
    }
}

/**
 * User-visible provider configuration. Keys are held exclusively in the
 * existing Android Keystore-backed GroqKeyStore, never in this preferences file.
 */
class HybridSettings(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = context.applicationContext.getSharedPreferences(
        "ignacio_hybrid_v1", Context.MODE_PRIVATE)

    // Cloud-only execution until the owner re-enables hybrid inference.
    fun mode(): HybridMode = HybridMode.ONLINE

    fun setMode(value: HybridMode) {
        check(prefs.edit().putString("mode", value.name).commit()) {
            "Unable to save the hybrid mode"
        }
    }

    fun service(): CloudService {
        val chosen = runCatching {
            CloudService.valueOf(prefs.getString("service", CloudService.DEEPSEEK.name)
                ?: CloudService.DEEPSEEK.name)
        }.getOrDefault(CloudService.DEEPSEEK)
        // No automatic provider rotation: selected provider remains authoritative.
        return if (MeteredCloudPolicy.eligible(chosen) ||
            ManualFreeProviderPolicy.allowed(chosen)) chosen else CloudService.DEEPSEEK
    }

    fun setService(value: CloudService) {
        check(prefs.edit().putString("service", value.name).commit()) {
            "Unable to save cloud service"
        }
    }

    fun model(service: CloudService = service()): String {
        val stored = prefs.getString("model_" + service.name, service.defaultModel)
            .orEmpty().ifBlank { service.defaultModel }
        // Legacy builds saved 2.5 defaults that Google may reject for new projects.
        // Migrate only these two old built-in Gemini defaults; preserve other owner IDs.
        if (ManualFreeProviderPolicy.allowed(service))
            return ManualFreeProviderPolicy.fixedModel(service)
        if (service == CloudService.DEEPSEEK &&
            stored in setOf("deepseek-chat", "deepseek-reasoner"))
            return CloudService.DEEPSEEK.defaultModel
        return if (service == CloudService.GEMINI &&
            stored in setOf("gemini-2.5-flash", "gemini-2.5-flash-lite"))
            CloudService.GEMINI.defaultModel else stored
    }

    fun setModel(service: CloudService, model: String) {
        require(validModel(model)) { "Invalid model identifier" }
        if (ManualFreeProviderPolicy.allowed(service)) {
            require(model == ManualFreeProviderPolicy.fixedModel(service)) {
                "Free provider is locked to the published zero-price model."
            }
        }
        check(prefs.edit().putString("model_" + service.name, model.trim()).commit()) {
            "Unable to save cloud model"
        }
    }

    fun endpoint(): String = prefs.getString("openai_endpoint", CloudService.OPENAI.baseUrl)
        .orEmpty().ifBlank { CloudService.OPENAI.baseUrl }

    fun setEndpoint(baseUrl: String) {
        require(validEndpoint(baseUrl)) {
            "Use public HTTPS only; no credentials, IP addresses or query strings"
        }
        check(prefs.edit().putString("openai_endpoint", baseUrl.trim().trimEnd('/')).commit()) {
            "Unable to save endpoint"
        }
    }

    companion object {
        fun validModel(value: String): Boolean =
            value.trim().matches(Regex("[A-Za-z0-9][A-Za-z0-9._:/-]{0,95}"))

        fun validEndpoint(raw: String): Boolean {
            return try {
                val url = raw.trim()
                if (url.length !in 12..500 || url.contains('\\')) false
                else {
                    val uri = URI(url)
                    val host = uri.host
                    host != null && uri.scheme.equals("https", true) &&
                        uri.userInfo == null && uri.port == -1 &&
                        uri.query == null && uri.fragment == null &&
                        host.matches(Regex("[A-Za-z][A-Za-z0-9.-]*\\.[A-Za-z]{2,}")) &&
                        !host.endsWith(".local", true) &&
                        !host.endsWith(".internal", true) &&
                        !host.endsWith(".localhost", true) &&
                        uri.path.matches(Regex("[A-Za-z0-9/_-]*")) &&
                        !uri.path.contains("..") && !uri.path.contains("//")
                }
            } catch (_: Exception) { false }
        }
    }
}
