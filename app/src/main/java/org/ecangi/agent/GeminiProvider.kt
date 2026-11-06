package org.ecangi.agent

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Gemini REST adapter. Converts native Gemini functionCall/functionResponse to the
 * OpenAI-shaped tool envelope already understood by AgentReasoningLoop.
 * Model is configurable because older 1.5 Flash identifiers may be retired.
 */
class GeminiProvider(private val model: String = "gemini-2.5-flash") : LLMProvider {
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS).build()

    override fun ask(apiKey: String, turns: JSONArray, toolDefinitions: JSONArray): JSONObject {
        require(apiKey.isNotBlank()) { "Gemini key is missing" }
        val contents = JSONArray()
        var system = ""
        for (i in 0 until turns.length()) {
            val msg = turns.getJSONObject(i)
            when (msg.optString("role")) {
                "system" -> system += msg.optString("content") + "\n"
                "user", "assistant" -> {
                    val role = if (msg.optString("role") == "assistant") "model" else "user"
                    val parts = JSONArray()
                    val txt = msg.optString("content")
                    if (txt.isNotBlank()) parts.put(JSONObject().put("text", txt))
                    val calls = msg.optJSONArray("tool_calls")
                    if (calls != null) for (j in 0 until calls.length()) {
                        val fn = calls.getJSONObject(j).getJSONObject("function")
                        parts.put(JSONObject().put("functionCall", JSONObject()
                            .put("name", fn.getString("name"))
                            .put("args", JSONObject(fn.getString("arguments")))))
                    }
                    if (parts.length() > 0) contents.put(JSONObject().put("role", role).put("parts", parts))
                }
                "tool" -> {
                    // Gemini function responses must be user-role parts.
                    val name = msg.optString("name", "tool")
                    val payload = runCatching { JSONObject(msg.optString("content")) }
                        .getOrElse { JSONObject().put("result", msg.optString("content")) }
                    contents.put(JSONObject().put("role", "user").put("parts", JSONArray()
                        .put(JSONObject().put("functionResponse", JSONObject().put("name", name).put("response", payload)))))
                }
            }
        }
        val functions = JSONArray()
        for (i in 0 until toolDefinitions.length()) {
            val fn = toolDefinitions.getJSONObject(i).getJSONObject("function")
            functions.put(JSONObject().put("name", fn.getString("name"))
                .put("description", fn.optString("description"))
                .put("parameters", fn.getJSONObject("parameters")))
        }
        val body = JSONObject().put("contents", contents)
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("generationConfig", JSONObject().put("temperature", 0.1))
            .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", functions)))
        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
            .header("x-goog-api-key", apiKey)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) error("Gemini HTTP ${response.code}: ${raw.take(400)}")
            val parts = JSONObject(raw).getJSONArray("candidates").getJSONObject(0)
                .getJSONObject("content").getJSONArray("parts")
            val answer = JSONObject()
            val toolCalls = JSONArray()
            val text = StringBuilder()
            for (i in 0 until parts.length()) {
                val part = parts.getJSONObject(i)
                if (part.has("text")) text.append(part.getString("text"))
                val call = part.optJSONObject("functionCall") ?: continue
                val fn = JSONObject().put("name", call.getString("name"))
                    .put("arguments", call.optJSONObject("args")?.toString() ?: "{}")
                toolCalls.put(JSONObject().put("id", "gemini-${System.nanoTime()}-$i")
                    .put("type", "function").put("function", fn))
            }
            answer.put("content", text.toString())
            if (toolCalls.length() > 0) answer.put("tool_calls", toolCalls)
            return answer
        }
    }
}
