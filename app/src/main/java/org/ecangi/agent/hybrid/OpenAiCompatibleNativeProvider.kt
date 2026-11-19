package org.ecangi.agent.hybrid

import com.ecangi.agent.network.NetworkDiagnostics
import com.ecangi.agent.network.NetworkErrorCategory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/** Standard OpenAI Chat Completions protocol; supports Gemini's compatibility API. */
class OpenAiCompatibleNativeProvider(
    private val key: () -> String,
    private val service: CloudService,
    private val settings: HybridSettings,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                val allowed = Dns.SYSTEM.lookup(hostname).filter { address ->
                    val bytes = address.address
                    if (bytes.size != 4 || address.isAnyLocalAddress ||
                        address.isLoopbackAddress || address.isLinkLocalAddress ||
                        address.isSiteLocalAddress || address.isMulticastAddress) false
                    else {
                        val a = bytes[0].toInt() and 255
                        val b = bytes[1].toInt() and 255
                        a in 1..223 && a !in listOf(0, 10, 127) &&
                            !(a == 100 && b in 64..127) &&
                            !(a == 169 && b == 254) &&
                            !(a == 192 && b == 0) &&
                            !(a == 198 && b in 18..19)
                    }
                }
                if (allowed.isEmpty()) throw IOException("No permitted public HTTPS target")
                return allowed
            }
        })
        .followRedirects(false).followSslRedirects(false)
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(80, TimeUnit.SECONDS).callTimeout(110, TimeUnit.SECONDS).build()
) : LLMProvider {
    override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
        withContext(Dispatchers.IO) {
            require(toolChoice in setOf("auto", "none", "required"))
            val secret = key().trim()
            check(secret.isNotBlank()) { "CLOUD_API_KEY_NOT_CONFIGURED" }
            val endpoint = when (service) {
                CloudService.OPENAI -> settings.endpoint()
                else -> service.baseUrl
            }
            require(HybridSettings.validEndpoint(endpoint)) { "Invalid cloud endpoint" }
            val body = JSONObject()
                .put("model", if (ManualFreeProviderPolicy.allowed(service))
                    ManualFreeProviderPolicy.fixedModel(service) else settings.model(service))
                .put("messages", messages)
                .put("max_tokens", if (service == CloudService.DEEPSEEK) 8192 else 4096)
            if (service == CloudService.DEEPSEEK) {
                // DeepSeek thinking mode rejects tool_choice=required (HTTP 400).
                // Required research calls use non-thinking mode; the subsequent
                // analysis and tool rounds use high-effort reasoning.
                body.put("thinking", JSONObject().put("type",
                    if (toolChoice == "required") "disabled" else "enabled"))
                if (toolChoice != "required") body.put("reasoning_effort", "high")
            }
            if (tools.length() > 0 && toolChoice != "none") {
                body.put("tools", tools).put("tool_choice", toolChoice)
            } else if (toolChoice == "required") error("No registered tools available")
            // No paid model IDs or vendor-defined fallback arrays on any free route.
            val request = Request.Builder()
                .url(endpoint.trimEnd('/') + "/chat/completions")
                .header("Authorization", "Bearer $secret")
                .header("Accept", "application/json")
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .build()
            try {
                client.newCall(request).execute().use { response ->
                if (response.code !in 200..299)
                    throw IOException("Cloud provider HTTP " + response.code)
                val raw = response.body?.string()
                    ?: throw IOException("Cloud provider returned no response")
                if (raw.length > 2_000_000) throw IOException("Cloud response exceeds size limit")
                val choice = JSONObject(raw).getJSONArray("choices").getJSONObject(0)
                val message = choice.getJSONObject("message")
                val finishReason = choice.optString("finish_reason")
                if (finishReason == "length") {
                    throw IOException("CLOUD_OUTPUT_TRUNCATED: increase model output limit or divide the task")
                }
                val calls = message.optJSONArray("tool_calls") ?: JSONArray()
                val parsed = (0 until minOf(calls.length(), 8)).map { index ->
                    val call = calls.getJSONObject(index)
                    require(call.getString("type") == "function")
                    val fn = call.getJSONObject("function")
                    NativeToolCall(call.getString("id"), fn.getString("name"),
                        fn.getString("arguments"))
                }
                ModelTurn(
                    content = if (message.isNull("content")) null
                        else message.optString("content", ""),
                    toolCalls = parsed,
                    reasoningContent = message.optString("reasoning_content")
                        .takeIf { it.isNotBlank() }
                )
                }
            } catch (e: CancellationException) { throw e }
              catch (e: IOException) {
                // Do not include response bodies, URLs, prompt text or API keys in diagnostics.
                val code = Regex("HTTP\\s+(\\d{3})").find(e.message.orEmpty())
                    ?.groupValues?.getOrNull(1)?.toIntOrNull() ?: -1
                val category = if (code in 400..599)
                    NetworkErrorCategory.HTTP_CLIENT_OR_SERVER_ERROR else NetworkDiagnostics.category(e)
                throw IOException("CLOUD_PROVIDER_${service.name}: " +
                    if (e.message.orEmpty().startsWith("CLOUD_OUTPUT_TRUNCATED"))
                        "OUTPUT_TRUNCATED: response hit provider output limit" else
                        NetworkDiagnostics.diagnostic(category, code), e)
            }
        }
}
