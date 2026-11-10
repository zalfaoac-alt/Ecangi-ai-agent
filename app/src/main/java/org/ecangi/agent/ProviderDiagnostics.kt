package org.ecangi.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Diagnostic requests can consume provider quota; run only on explicit user action. */
object ProviderDiagnostics {
    val names = listOf("groq", "gemini", "openrouter", "cloudflare", "deepseek")
    fun testConnection(context: Context, name: String): String {
        require(name in names)
        val key = GroqKeyStore(context, name).read()
        if (key.isBlank()) return "No key"
        if (name == "cloudflare" && CloudflareAccountSettings(context).accountId().isBlank())
            return "Missing Account ID"
        val provider: ChatTransport = when (name) {
            "groq" -> GroqTransport()
            "gemini" -> GeminiProvider()
            "openrouter" -> OpenRouterProvider()
            "cloudflare" -> CloudflareProvider(context)
            else -> DeepSeekProvider()
        }
        return try {
            provider.ask(key, JSONArray().put(JSONObject().put("role", "system").put("content", "Reply ONLY with a JSON object containing type and answer fields.")).put(JSONObject().put("role", "user").put("content", "Hi")))
            "Success (200; completion received)"
        } catch (e: GroqHttpException) { "Failed (${e.statusCode})" }
          catch (e: ProviderHttpException) {
            val safe = e.serverMessage.replace(Regex("(?i)(sk-|gsk_)[a-z0-9_-]{8,}"), "[REDACTED]")
                .replace(Regex("(?i)bearer\\s+[^\\s]+"), "Bearer [REDACTED]").take(180)
            "Failed (${e.statusCode})" + if (safe.isBlank()) "" else ": $safe"
        }
          catch (e: Exception) { "Failed (${e.javaClass.simpleName})" }
    }
}
