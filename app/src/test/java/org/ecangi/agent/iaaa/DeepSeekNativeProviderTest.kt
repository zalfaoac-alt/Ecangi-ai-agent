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
        assertEquals(null, result.content)
        assertTrue(result.toolCalls.isEmpty())
    }

    @Test fun stopFinishReasonRetainsNormalBehavior() = runBlocking {
        val request = AtomicReference<JSONObject>()
        val result = DeepSeekNativeProvider({ "test-key" },
            client = fakeResponse("stop", request)).complete(JSONArray(), JSONArray(), "none")
        assertEquals("stop", result.finishReason)
        assertEquals("[]", result.content)
    }

    @Test fun requestUsesCurrentModelWithThinkingDisabledAnd8192Tokens() = runBlocking {
        DeepSeekNativeProvider.preferred = 0
        val request = AtomicReference<JSONObject>()
        DeepSeekNativeProvider({ "test-key" }, client = fakeResponse("stop", request))
            .complete(JSONArray(), JSONArray(), "none")
        assertEquals(8192, request.get().getInt("max_tokens"))
        assertEquals("deepseek-flash", request.get().getString("model"))
        assertEquals("disabled", request.get().getJSONObject("thinking").getString("type"))
    }

    /** First answer: unknown model (or any given code/body); then a normal completion. */
    private fun firstFails(code: Int, body: String, seen: MutableList<JSONObject>): OkHttpClient =
        OkHttpClient.Builder().addInterceptor { chain ->
            val buffer = Buffer()
            chain.request().body!!.writeTo(buffer)
            seen += JSONObject(buffer.readUtf8())
            val ok = JSONObject().put("choices", JSONArray().put(JSONObject()
                .put("finish_reason", "stop").put("message", JSONObject().put("content", "fine"))))
            val (status, text) = if (seen.size == 1) code to body else 200 to ok.toString()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(status).message("x")
                .body(text.toResponseBody("application/json".toMediaType())).build()
        }.build()

    @Test fun unknownModelFallsBackOnceAndIsRemembered() = runBlocking {
        DeepSeekNativeProvider.preferred = 0
        val seen = mutableListOf<JSONObject>()
        val provider = DeepSeekNativeProvider({ "test-key" },
            client = firstFails(400, "{\"error\":{\"message\":\"Model Not Exist\"}}", seen))
        assertEquals("fine", provider.complete(JSONArray(), JSONArray(), "none").content)
        assertEquals(listOf("deepseek-flash", "deepseek-chat"), seen.map { it.getString("model") })
        assertTrue(!seen[1].has("thinking"))
        provider.complete(JSONArray(), JSONArray(), "none")
        assertEquals("deepseek-chat", seen[2].getString("model"))
        DeepSeekNativeProvider.preferred = 0
    }

    @Test fun otherErrorsAreNotRetriedAndKeepTheirCode() = runBlocking {
        DeepSeekNativeProvider.preferred = 0
        val seen = mutableListOf<JSONObject>()
        val provider = DeepSeekNativeProvider({ "test-key" },
            client = firstFails(401, "{\"error\":{\"message\":\"Authentication Fails\"}}", seen))
        val error = runCatching { provider.complete(JSONArray(), JSONArray(), "none") }.exceptionOrNull()
        assertTrue(error is IOException && error.message!!.startsWith("DeepSeek HTTP 401"))
        assertEquals(1, seen.size)
    }

    @Test fun wireHttpFailureDoesNotRetainTheServerErrorBody() = runBlocking {
        DeepSeekNativeProvider.preferred = 0
        val requests = mutableListOf<JSONObject>()
        val marker = "redacted-test-sentinel"
        val provider = DeepSeekNativeProvider({ "fixture-only" },
            client = firstFails(401, """{"error":{"message":"$marker"}}""", requests))
        val failure = runCatching { provider.complete(JSONArray(), JSONArray(), "none") }.exceptionOrNull()!!
        assertEquals(ProviderErrors.Failure(ProviderErrors.Kind.AUTHENTICATION, ProviderErrors.Vendor.DEEPSEEK, 401),
            ProviderErrors.classify(failure))
        assertEquals("DeepSeek HTTP 401", failure.message)
        assertEquals(1, requests.size)
    }

    @Test fun malformedOrFilteredSuccessfulHttpIsNotACompletedAnswer() = runBlocking {
        for ((raw, expected) in listOf(
            "" to ProviderErrors.Kind.EMPTY_RESPONSE,
            "{malformed" to ProviderErrors.Kind.PROTOCOL,
            """{"choices":[{"finish_reason":"content_filter","message":{"content":"fixture cannot appear"}}]}""" to ProviderErrors.Kind.BLOCKED,
            """{"choices":[{"finish_reason":"tool_calls","message":{"tool_calls":[]}}]}""" to ProviderErrors.Kind.PROTOCOL
        )) {
            DeepSeekNativeProvider.preferred = 0
            val provider = DeepSeekNativeProvider({ "fixture-only" }, client = firstFails(200, raw, mutableListOf()))
            val failure = runCatching { provider.complete(JSONArray(), JSONArray(), "none") }.exceptionOrNull()!!
            assertEquals(expected, ProviderErrors.classify(failure).kind)
            assertTrue(!failure.message.orEmpty().contains("fixture cannot appear"))
        }
    }

    @Test fun unknownModelDetectionNeedsSpecificProviderSignals() {
        assertTrue(DeepSeekNativeProvider.isUnknownModel(400, "Model Not Exist"))
        assertTrue(DeepSeekNativeProvider.isUnknownModel(400, "unknown parameter: thinking"))
        assertTrue(!DeepSeekNativeProvider.isUnknownModel(400, "Invalid model message format and thinking configuration"))
        assertTrue(!DeepSeekNativeProvider.isUnknownModel(400, "Invalid request: messages"))
        assertTrue(!DeepSeekNativeProvider.isUnknownModel(401, "model"))
    }

    /** Audit P8-001: after a fallback, the main model is tried first again once the wait has passed. */
    @Test fun aFallbackIsTemporary() {
        val wait = DeepSeekNativeProvider.RETRY_MAIN_MILLIS
        assertEquals(0, DeepSeekNativeProvider.startIndex(0, 0, 10))
        assertEquals(1, DeepSeekNativeProvider.startIndex(1, 1_000, 1_000 + wait - 1))
        assertEquals(0, DeepSeekNativeProvider.startIndex(1, 1_000, 1_000 + wait))
    }
}
