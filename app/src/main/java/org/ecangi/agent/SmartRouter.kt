package org.ecangi.agent

import android.content.Context
import android.util.Log
import org.json.JSONArray
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap

class VisionProviderUnavailableException : IllegalStateException("تحليل الصور يتطلب مفتاح Gemini صالح")

class AllProvidersUnavailableException : IllegalStateException("جميع مزودي الذكاء الاصطناعي غير متاحين حالياً. يرجى التحقق من اتصالك بالإنترنت أو مفاتيح API.")

/** Credential-driven model routing. Tool execution remains in AgentReasoningLoop. */
class SmartRouter(
    context: Context,
    providers: List<Pair<String, ChatTransport>>? = null,
    private val credentialProvider: (String) -> String = { name -> GroqKeyStore(context.applicationContext, name).read() },
    private val providerEnabled: (String) -> Boolean = { name -> ProviderSettings(context.applicationContext).enabled(name) },
    private val enforceCredentialFormat: Boolean = true,
    private val routingPolicy: RoutingPolicy = if (providers == null) ProductionRoutingPolicy else InjectedProviderRoutingPolicy
) : ChatTransport, NativeToolTransport {
    private val app = context.applicationContext
    private val configuredProviders = providers ?: defaultProviders(context)
    private val adapters: Map<String, ChatTransport> = configuredProviders.toMap()
    // Cooldowns belong to this router instance; never let another session's 429 suppress providers.
    // Injected test routers get isolated health; production routers share live diagnostics.
    private val health = if (configuredProviders.any { it.second is GroqTransport || it.second is GeminiProvider || it.second is DeepSeekProvider || it.second is OpenRouterProvider || it.second is CloudflareProvider }) sharedHealth else ProviderHealthTracker()
    fun providerHealth(): Map<String, ProviderHealth> = health.snapshot(adapters.keys) { name -> runCatching { credentialProvider(name) }.getOrNull() }
    @Volatile var lastUsedProvider: String? = null
        private set

    companion object {
        fun defaultProviders(context: Context): List<Pair<String, ChatTransport>> = listOf(
            "groq" to GroqTransport(),
            "deepseek" to DeepSeekProvider(),
            "openrouter" to OpenRouterProvider(),
            "gemini" to GeminiProvider(),
            "cloudflare" to CloudflareProvider(context.applicationContext)
        )
        private val sharedHealth = ProviderHealthTracker()
        private val lastSuccessful = java.util.concurrent.atomic.AtomicReference<String?>(null)
        fun currentProvider(): String? = lastSuccessful.get()
    }

    private fun preflightCheck(provider: String): Boolean {
        if (!providerEnabled(provider) || adapters[provider] == null) return false
        val key = runCatching { credentialProvider(provider) }.getOrNull() ?: return false
        if (enforceCredentialFormat && !ApiKeyFormat.isValid(provider, key)) return false
        if (provider == "cloudflare" &&
            !runCatching { CloudflareAccountSettings(app).accountId().matches(Regex("[a-fA-F0-9]{32}")) }.getOrDefault(false)
        ) return false
        return true
    }

    override fun completeNative(key: String, messages: JSONArray, tools: JSONArray, choice: String): org.json.JSONObject {
        // Native calls must never fall back to providers that do not support their protocol.
        require(providerEnabled("deepseek") && preflightCheck("deepseek")) {
            "DeepSeek is not enabled or its credentials are invalid"
        }
        val adapter = adapters["deepseek"] as? NativeToolTransport
            ?: error("DeepSeek native transport unavailable")
        return adapter.completeNative(credentialProvider("deepseek"), messages, tools, choice)
    }

    override fun ask(key: String, turns: JSONArray): String {
        // Inspect each turn without concatenating potentially multi-megabyte Base64 payloads.
        val hasImage = (0 until turns.length()).any {
            turns.optJSONObject(it)?.optString("content")?.contains("[IGNACIO_IMAGE_JPEG_BASE64]") == true
        }
        val hasVideo = (0 until turns.length()).any {
            turns.optJSONObject(it)?.optString("content")?.contains("[IGNACIO_VIDEO") == true
        }
        // Image/video payloads are Gemini-only. No silent downgrade to a text-only model.
        val routingDecision = routingPolicy.decide(turns)
        val order = routingDecision.eligibleProviders
        val errors = mutableListOf<String>()
        val excluded = mutableListOf<String>()
        val candidates = order.filter { name ->
            val reason = when {
                !providerEnabled(name) -> "Disabled"
                !preflightCheck(name) -> "Preflight rejected"
                health.status(name, runCatching { credentialProvider(name) }.getOrNull()).status != ProviderHealthStatus.AVAILABLE -> "Health: ${health.status(name, runCatching { credentialProvider(name) }.getOrNull()).reason}"
                else -> {
                    val keyState = runCatching { credentialProvider(name) }
                    when {
                        keyState.isFailure -> "Key storage error: ${keyState.exceptionOrNull()?.javaClass?.simpleName}"
                        keyState.getOrNull().isNullOrBlank() -> "Key is blank"
                        name == "cloudflare" && runCatching { CloudflareAccountSettings(app).accountId().isNotBlank() }.getOrDefault(false).not() -> "Account ID missing"
                        else -> null
                    }
                }
            }
            if (reason != null) {
                excluded.add("$name: $reason")
                Log.i("IgnacioRouter", "Excluded $name: $reason")
            }
            reason == null
        }
        if (candidates.isEmpty()) {
            if (hasImage || hasVideo) throw VisionProviderUnavailableException()
            throw AllProvidersUnavailableException()
        }
        for (name in candidates) {
            try {
                val answer = requireNotNull(adapters[name]).ask(credentialProvider(name), turns)
                // Normalize only inert final answers. Never reinterpret malformed tool requests.
                val normalized = SafeFinalResponse.normalize(answer)
                    ?: throw IllegalStateException("Invalid agent response contract")
                check(ProviderRoutingPolicy.isAgentResponseValid(normalized)) { "Invalid agent response contract" }
                ProviderDiagnostics.record(name, name, "runtime-discovered", 200, "Success")
                lastUsedProvider = name
                lastSuccessful.set(name)
                health.recordSuccess(name)
                Log.i("IgnacioRouter", "Provider selected: $name")
                return normalized
            } catch (e: Exception) {
                val code = when (e) {
                    is GroqHttpException -> e.statusCode
                    is ProviderHttpException -> e.statusCode
                    else -> null
                }
                health.recordFailure(name, e, runCatching { credentialProvider(name) }.getOrNull())
                val safeReason = if (code != null) "HTTP $code" else e.javaClass.simpleName
                ProviderDiagnostics.record(name, name, "runtime", code, safeReason)
                errors.add("$name: $safeReason")
                Log.w("IgnacioRouter", "Provider $name unavailable: $safeReason")
                // No tool action is executed by the router; switching transports is safe here.
                if (!routingDecision.fallbackAllowed) break
            }
        }
        if (hasImage || hasVideo) throw VisionProviderUnavailableException()
        throw AllProvidersUnavailableException()
    }
}
