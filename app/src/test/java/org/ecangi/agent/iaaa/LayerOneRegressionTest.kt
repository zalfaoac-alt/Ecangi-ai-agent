package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.ecangi.agent.iaaa.cognitive.DeepThinking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class LayerOneRegressionTest {
    @Test fun failedDeepRouteCannotReopenInTheSameUserRequest() = runBlocking {
        val attempts = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val buffer = Buffer()
            chain.request().body!!.writeTo(buffer)
            val mode = JSONObject(buffer.readUtf8()).optJSONObject("thinking")?.optString("type") ?: "legacy"
            attempts += mode
            val deep = mode == "enabled"
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(if (deep) 503 else 200).message("synthetic")
                .body((if (deep) "{}" else """{"choices":[{"finish_reason":"stop","message":{"content":"answer"}}]}""").toResponseBody())
                .build()
        }.build()
        val provider = DeepSeekNativeProvider({ "fixture" }, models = listOf("deepseek-flash"), client = client)
        withContext(DeepThinking()) {
            val args = JSONObject().put("reason", "compare evidence")
            DeepThinking.Tool().execute(args)
            assertEquals("answer", provider.complete(JSONArray(), JSONArray(), "none").content)
            DeepThinking.Tool().execute(args)
            assertEquals("answer", provider.complete(JSONArray(), JSONArray(), "none").content)
        }
        assertEquals(listOf("enabled", "enabled", "disabled", "disabled"), attempts)
    }
}
