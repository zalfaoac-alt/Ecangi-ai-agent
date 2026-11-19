package org.ecangi.agent.hybrid

import android.content.Context
import com.ecangi.agent.network.NetworkDiagnostics
import com.ecangi.agent.network.NetworkErrorCategory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.ecangi.agent.GroqKeyStore
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Read-only model-catalog preflight; does not make a chargeable completion call. */
object ProviderHealthProbe {
    data class Result(val available: Boolean, val details: String)
    private val client = OkHttpClient.Builder()
        .connectTimeout(7, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()

    suspend fun inspect(context: Context, service: CloudService): Result = withContext(Dispatchers.IO) {
        val key = GroqKeyStore(context, service.keyStoreId).read().trim()
        if (key.isBlank()) return@withContext Result(false, "API key missing for ${service.name}")
        val model = HybridSettings(context).model(service)
        val endpoint = when (service) {
            CloudService.GEMINI -> "https://generativelanguage.googleapis.com/v1beta/models"
            CloudService.DEEPSEEK -> "https://api.deepseek.com/models"
            CloudService.OPENAI -> "https://api.openai.com/v1/models"
            CloudService.OPENROUTER_FREE -> "https://openrouter.ai/api/v1/models"
            else -> return@withContext Result(false, "Unsupported provider")
        }
        try {
            val request = Request.Builder().url(endpoint).get()
                .header(if (service == CloudService.GEMINI) "x-goog-api-key" else "Authorization",
                    if (service == CloudService.GEMINI) key else "Bearer $key")
                .header("Accept", "application/json").build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext Result(false,
                    "${service.name} model catalog HTTP ${response.code}; " +
                        NetworkDiagnostics.diagnostic(NetworkErrorCategory.HTTP_CLIENT_OR_SERVER_ERROR, response.code))
                // The free router is a documented virtual model. A catalog GET
                // verifies authentication/HTTPS only; no completion is charged.
                if (service == CloudService.OPENROUTER_FREE) return@withContext Result(true,
                    "OpenRouter API reachable. Manual free router: openrouter/free; " +
                    "50 local daily attempts max. Inference/tool support not yet verified.")
                val root = JSONObject(response.body?.string()?.take(200_000).orEmpty())
                val models = root.optJSONArray(if (service == CloudService.GEMINI) "models" else "data")
                    ?: return@withContext Result(false, "Provider returned no model catalog")
                val found = (0 until models.length()).any { i ->
                    val row = models.optJSONObject(i) ?: return@any false
                    val id = row.optString(if (service == CloudService.GEMINI) "name" else "id")
                        .removePrefix("models/")
                    id == model
                }
                Result(found, if (found) "${service.name} catalog lists $model. " +
                    "Inference is not yet verified; billing tier depends on the account."
                else "${service.name} catalog does not list $model. Select a supported model in Settings.")
            }
        } catch (e: CancellationException) { throw e }
          catch (e: Exception) { Result(false, "Provider catalog check failed: ${e.javaClass.simpleName}") }
    }
}
