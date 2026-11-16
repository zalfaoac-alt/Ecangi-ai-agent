package org.ecangi.agent.iaaa

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Native tool-calling adapter. No legacy JSON final/tool envelope and no SmartRouter. */
class DeepSeekNativeProvider(
    private val apiKey: () -> String,
    private val model: String = "deepseek-chat",
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS).build()
) : LLMProvider {
    override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
        withContext(Dispatchers.IO) {
            require(toolChoice in setOf("auto", "none", "required"))
            val key = apiKey().trim()
            require(key.isNotBlank()) { "DeepSeek API key missing" }
            val body = JSONObject().put("model", model).put("messages", messages)
                .put("max_tokens", 2048)
            if (tools.length() > 0) {
                body.put("tools", tools)
                body.put("tool_choice", toolChoice)
            } else {
                require(toolChoice != "required") { "Cannot require tools when none are registered" }
            }
            val request = Request.Builder().url("https://api.deepseek.com/v1/chat/completions")
                .header("Authorization", "Bearer $key")
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("DeepSeek HTTP ${response.code}")
                val raw = response.body?.string() ?: throw IOException("Empty HTTP body")
                val choice = JSONObject(raw).getJSONArray("choices").getJSONObject(0)
                val message = choice.getJSONObject("message")
                val calls = message.optJSONArray("tool_calls") ?: JSONArray()
                val parsed = (0 until calls.length()).map { index ->
                    val call = calls.getJSONObject(index)
                    require(call.getString("type") == "function")
                    val function = call.getJSONObject("function")
                    NativeToolCall(call.getString("id"), function.getString("name"),
                        function.getString("arguments"))
                }
                ModelTurn(
                    content = if (message.isNull("content")) null else message.optString("content", ""),
                    toolCalls = parsed,
                    reasoningContent = if (message.isNull("reasoning_content")) null
                        else message.optString("reasoning_content", "")
                )
            }
        }
}
