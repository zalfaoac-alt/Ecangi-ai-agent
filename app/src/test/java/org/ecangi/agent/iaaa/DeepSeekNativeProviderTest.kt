package org.ecangi.agent.iaaa

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.json.JSONArray
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class DeepSeekNativeProviderTest {
    @Test fun cancellingModelResponseCancelsUnderlyingNetworkCall() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val observed = AtomicReference<okhttp3.Call>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            observed.set(chain.call())
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
            throw IOException("test call released")
        }.build()
        val provider = DeepSeekNativeProvider({ "placeholder-only" }, client = client)
        val job = launch(Dispatchers.Default) {
            provider.complete(JSONArray(), JSONArray(), "none")
        }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            job.cancelAndJoin()
            assertTrue("Model HTTP Call must be cancelled", observed.get().isCanceled())
        } finally {
            release.countDown()
        }
    }

    private fun fakeResponse(reason: String, capturedRequest: AtomicReference<JSONObject>): OkHttpClient =
        OkHttpClient.Builder().addInterceptor { chain ->
            val buffer = Buffer()
            chain.request().body!!.writeTo(buffer)
            capturedRequest.set(JSONObject(buffer.readUtf8()))
            val completion = JSONObject().put("choices", JSONArray().put(JSONObject()
                .put("finish_reason", reason).put("message", JSONObject()
                    .put("content", if (reason == "length") "[{\"text\":" else "[]"))))
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK")
                .body(completion.toString().toResponseBody("application/json".toMediaType()))
                .build()
        }.build()

    @Test fun lengthFinishReasonIsPropagatedWithoutTreatingPartialContentAsComplete() = runBlocking {
        val request = AtomicReference<JSONObject>()
        val result = DeepSeekNativeProvider({ "test-key" },
            client = fakeResponse("length", request)).complete(JSONArray(), JSONArray(), "none")
        assertEquals("length", result.finishReason)
        assertEquals("[{\"text\":", result.content)
        assertTrue(result.toolCalls.isEmpty())
    }

    @Test fun stopFinishReasonRetainsNormalBehavior() = runBlocking {
        val request = AtomicReference<JSONObject>()
        val result = DeepSeekNativeProvider({ "test-key" },
            client = fakeResponse("stop", request)).complete(JSONArray(), JSONArray(), "none")
        assertEquals("stop", result.finishReason)
        assertEquals("[]", result.content)
    }

    @Test fun requestUses8192TokensAndExistingDeepSeekChatModel() = runBlocking {
        val request = AtomicReference<JSONObject>()
        DeepSeekNativeProvider({ "test-key" }, client = fakeResponse("stop", request))
            .complete(JSONArray(), JSONArray(), "none")
        assertEquals(8192, request.get().getInt("max_tokens"))
        assertEquals("deepseek-chat", request.get().getString("model"))
    }
}
