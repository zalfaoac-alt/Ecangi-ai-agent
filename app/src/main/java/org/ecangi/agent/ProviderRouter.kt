package org.ecangi.agent

import android.content.Context
import android.util.Log
import org.json.JSONArray
import java.io.IOException
import java.net.SocketTimeoutException

/** Stable ordered failover: Gemini -> Groq -> OpenRouter; enabled providers only. */
class ProviderRouter(context: Context) : ChatTransport {
    private val settings = ProviderSettings(context.applicationContext)
    private val context = context.applicationContext
    private val providers: List<Pair<String, ChatTransport>> = listOf(
        "gemini" to GeminiProvider(),
        "groq" to GroqTransport(),
        "openrouter" to OpenRouterProvider()
    )
    private var active: String? = null

    @Synchronized override fun ask(key: String, turns: JSONArray): String {
        val hasImage = (0 until turns.length()).any { i ->
            turns.optJSONObject(i)?.optString("content").orEmpty().contains("[IGNACIO_IMAGE_JPEG_BASE64]")
        }
        if (hasImage) {
            val geminiKey = GroqKeyStore(context, "gemini").read()
            require(geminiKey.isNotBlank()) { "Gemini API key required for image requests" }
            return GeminiProvider().ask(geminiKey, turns)
        }
        val enabled = providers.filter { (name, _) ->
            settings.enabled(name) && runCatching { GroqKeyStore(context, name).read().isNotBlank() }.getOrDefault(false) }
        if (enabled.isEmpty()) throw IllegalStateException("Configure and enable a free provider in Settings.")
        // Transient recovery uses saved Gemini key without changing user preferences.
        val geminiRecovery = runCatching { GroqKeyStore(context, "gemini").read().isNotBlank() }.getOrDefault(false)
        val ordered = if (geminiRecovery && enabled.any { it.first == "groq" } &&
            enabled.none { it.first == "gemini" }) {
            enabled + ("gemini" to GeminiProvider())
        } else enabled
        var lastError: Exception? = null
        for ((name, adapter) in ordered) {
            try {
                val credential = GroqKeyStore(context, name).read()
                val answer = adapter.ask(credential, turns)
                active = name
                return answer
            } catch (e: Exception) {
                lastError = e
                Log.e("IgnacioProvider", "Provider $name failed: ${e.javaClass.simpleName}; HTTP status if available", e)
                val recoverable = e is SocketTimeoutException || e is IOException ||
                    (e is GroqHttpException && e.statusCode in setOf(400, 404, 429, 500, 502, 503, 504)) ||
                    (e is ProviderHttpException && e.statusCode in setOf(400, 404, 429, 500, 502, 503, 504))
                if (!recoverable && e !is ProviderHttpException && e !is GroqHttpException) throw e
            }
        }
        throw IllegalStateException("All configured providers failed: " + (lastError?.message ?: "unknown"), lastError)
    }
}

class ProviderHttpException(val statusCode: Int, val providerName: String) :
    Exception("$providerName HTTP $statusCode")
