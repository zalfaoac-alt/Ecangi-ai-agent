package org.ecangi.agent

import android.content.Context
import org.json.JSONArray
import java.io.IOException
import java.net.SocketTimeoutException

/** Stable ordered failover: Groq -> Gemini in v2.5.0. */
class ProviderRouter(context: Context) : ChatTransport {
    private val settings = ProviderSettings(context.applicationContext)
    private val context = context.applicationContext
    private val providers: List<Pair<String, ChatTransport>> = listOf(
        "groq" to GroqTransport(),
        "gemini" to GeminiProvider()
    )
    private var active: String? = null

    @Synchronized override fun ask(key: String, turns: JSONArray): String {
        val enabled = providers.filter { settings.enabled(it.first) &&
            runCatching { GroqKeyStore(context, it.first).read().isNotBlank() }.getOrDefault(false) }
        if (enabled.isEmpty()) throw IllegalStateException("Configure and enable a free provider in Settings.")
        val ordered = enabled.sortedBy { if (it.first == active) 0 else 1 }
        var lastError: Exception? = null
        for ((name, adapter) in ordered) {
            try {
                val credential = GroqKeyStore(context, name).read()
                val answer = adapter.ask(credential, turns)
                active = name
                return answer
            } catch (e: Exception) {
                lastError = e
                val recoverable = e is SocketTimeoutException || e is IOException ||
                    (name == "groq" && e is IllegalStateException) ||
                    (e is GroqHttpException && (e.statusCode in setOf(404, 429, 500, 502, 503, 504) ||
                        (e.statusCode == 400 && e.errorBody?.contains("model_decommissioned") == true))) ||
                    (e is ProviderHttpException && e.statusCode in setOf(404, 429, 500, 502, 503, 504))
                if (!recoverable) throw e
            }
        }
        throw IllegalStateException("الخدمة غير متاحة حالياً، يرجى المحاولة لاحقاً", lastError)
    }
}

class ProviderHttpException(val statusCode: Int, val providerName: String) :
    Exception("$providerName HTTP $statusCode")
