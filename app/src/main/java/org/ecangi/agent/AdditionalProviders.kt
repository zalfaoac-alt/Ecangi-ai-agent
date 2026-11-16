package org.ecangi.agent

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** HTTP status checks do not expose tokens or response bodies. */
interface TestableProvider : ChatTransport {
    fun testConnection(key: String): String = try {
        ask(key, JSONArray().put(JSONObject().put("role", "user").put("content", "Hi")))
        "Success (200)"
    } catch (e: GroqHttpException) { "Failed (${e.statusCode})" }
      catch (e: ProviderHttpException) { "Failed (${e.statusCode})" }
      catch (e: Exception) { "Failed (${e.javaClass.simpleName})" }
}

internal object ProviderHttp {
    private val client = OkHttpClient.Builder().connectTimeout(7, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).callTimeout(15, TimeUnit.SECONDS).build()
    // DeepSeek reasoning may exceed the generic adapter's 15-second call deadline.
    val deepSeekClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS).build()
    fun post(url: String, key: String, payload: JSONObject, provider: String, headers: Map<String, String> = emptyMap(), clientOverride: OkHttpClient = client): JSONObject {
        require(key.isNotBlank()) { "$provider key required" }
        val request = Request.Builder().url(url)
            .header("Authorization", "Bearer $key")
            .header("Content-Type", "application/json")
        headers.forEach { (name, value) -> request.header(name, value) }
        clientOverride.newCall(request.post(payload.toString().toRequestBody("application/json".toMediaType())).build())
            .execute().use { response ->
                if (!response.isSuccessful) {
                    val detail = runCatching {
                        val raw = response.body?.string().orEmpty().take(1500)
                        val obj = JSONObject(raw)
                        val err = obj.optJSONObject("error")
                        (err?.optString("message") ?: obj.optString("message")).take(180)
                    }.getOrDefault("")
                    throw ProviderHttpException(response.code, provider, detail)
                }
                return JSONObject(response.body?.string() ?: error("Empty $provider response"))
            }
    }
    fun messages(turns: JSONArray): JSONArray = JSONArray().also { output ->
        for (i in 0 until turns.length()) {
            val item = turns.getJSONObject(i)
            output.put(JSONObject().put("role", item.getString("role")).put("content", item.getString("content")))
        }
    }
    fun answer(json: JSONObject): String =
        json.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
}

class DeepSeekProvider : TestableProvider {
    override fun ask(key: String, turns: JSONArray): String =
        DeepSeekResponsePolicy.retryBlankOnce {
            val payload = JSONObject().put("model", "deepseek-chat")
                .put("response_format", JSONObject().put("type", "json_object"))
                .put("max_tokens", 2048)
                .put("messages", DeepSeekRequestPolicy.jsonMessages(turns))
            ProviderHttp.answer(ProviderHttp.post("https://api.deepseek.com/v1/chat/completions",
                key, payload, "DeepSeek", clientOverride = ProviderHttp.deepSeekClient))
        }
}

class CloudflareProvider(private val context: Context) : TestableProvider {
    override fun ask(key: String, turns: JSONArray): String {
        val accountId = CloudflareAccountSettings(context).accountId()
        require(accountId.matches(Regex("[a-fA-F0-9]{32}"))) { "Cloudflare Account ID missing or invalid" }
        val prompt = buildString {
            for (i in 0 until turns.length()) {
                val item = turns.getJSONObject(i)
                append(item.optString("role")).append(": ").append(item.optString("content")).append("\n")
            }
        }
        val result = ProviderHttp.post(
            "https://api.cloudflare.com/client/v4/accounts/$accountId/ai/run/@cf/meta/llama-3-8b-instruct",
            key, JSONObject().put("prompt", prompt).put("max_tokens", 1024), "Cloudflare")
        check(result.optBoolean("success", true)) { "Cloudflare reported failure" }
        val answer = result.getJSONObject("result").getString("response")
        return if (runCatching { JSONObject(answer) }.isSuccess) answer else JSONObject().put("type", "final").put("answer", answer).toString()
    }
}

class CloudflareAccountSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("ignacio-provider-v1", Context.MODE_PRIVATE)
    fun accountId(): String = prefs.getString("cloudflare_account_id", "") ?: ""
    fun saveAccountId(value: String) {
        require(value.matches(Regex("[a-fA-F0-9]{32}")))
        check(prefs.edit().putString("cloudflare_account_id", value).commit())
    }
}
