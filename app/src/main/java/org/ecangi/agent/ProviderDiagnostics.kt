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
            provider.ask(key, JSONArray().put(JSONObject().put("role", "user").put("content",
                "Hi. Return JSON: {\\\"type\\\":\\\"final\\\",\\\"answer\\\":\\\"Hi\\\"}")))
            "Success (200)"
        } catch (e: GroqHttpException) { "Failed (${e.statusCode})" }
          catch (e: ProviderHttpException) { "Failed (${e.statusCode})" }
          catch (e: Exception) { "Failed (${e.javaClass.simpleName})" }
    }
}
