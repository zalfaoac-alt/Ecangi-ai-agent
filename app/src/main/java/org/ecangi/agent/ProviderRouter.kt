package org.ecangi.agent

import android.content.Context
import android.util.Log
import org.json.JSONArray

/** Only enabled providers with stored credentials are eligible for routing. */
class ProviderRouter(context: Context) : ChatTransport {
    private val app = context.applicationContext
    private val settings = ProviderSettings(app)
    private val adapters: Map<String, ChatTransport> = mapOf(
        "groq" to GroqTransport(),
        "deepseek" to DeepSeekProvider(),
        "openrouter" to OpenRouterProvider(),
        "cloudflare" to CloudflareProvider(app),
        "gemini" to GeminiProvider()
    )
    @Volatile var lastUsedProvider: String? = null
        private set

    @Synchronized override fun ask(key: String, turns: JSONArray): String {
        val hasImage = (0 until turns.length()).any { i ->
            turns.optJSONObject(i)?.optString("content").orEmpty().contains("[IGNACIO_IMAGE_JPEG_BASE64]")
        }
        val order = if (hasImage) listOf("gemini")
            else listOf("groq", "deepseek", "openrouter", "cloudflare", "gemini")
        val candidates = order.filter { name ->
            settings.enabled(name) && runCatching {
                GroqKeyStore(app, name).read().isNotBlank() &&
                    (name != "cloudflare" || CloudflareAccountSettings(app).accountId().isNotBlank())
            }.getOrDefault(false)
        }
        require(candidates.isNotEmpty()) { "No enabled provider with complete credentials. Check Settings." }
        val errors = mutableListOf<String>()
        for (name in candidates) {
            try {
                val answer = requireNotNull(adapters[name]).ask(GroqKeyStore(app, name).read(), turns)
                lastUsedProvider = name
                Log.i("IgnacioProvider", "Active provider: $name")
                return answer
            } catch (e: Exception) {
                val detail = when (e) {
                    is GroqHttpException -> "HTTP ${e.statusCode}"
                    is ProviderHttpException -> "HTTP ${e.statusCode}"
                    else -> e.javaClass.simpleName
                }
                errors.add("$name: $detail")
                Log.w("IgnacioProvider", "Provider $name failed: $detail")
            }
        }
        throw IllegalStateException("All providers failed: " + errors.joinToString("; "))
    }
}

class ProviderHttpException(val statusCode: Int, val providerName: String, val serverMessage: String = "") :
    Exception("$providerName HTTP $statusCode")
