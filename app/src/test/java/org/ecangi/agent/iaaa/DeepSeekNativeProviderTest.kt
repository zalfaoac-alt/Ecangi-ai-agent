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

    @Test fun promiseExtractionDoesNotReplayAnUnknownModelRequest() = runBlocking {
        val saved = DeepSeekNativeProvider.preferred
        val previousFallback = DeepSeekNativeProvider.fellBackAt
        val seen = mutableListOf<JSONObject>()
        val singleWrite = AtomicReference<Boolean>()
        val base = firstFails(400, """{"error":{"message":"Model Not Exist"}}""", seen)
        try {
            DeepSeekNativeProvider.preferred = 0
            val observed = base.newBuilder().apply {
                interceptors().add(0, okhttp3.Interceptor { chain ->
                    singleWrite.set(chain.request().body?.isOneShot())
                    chain.proceed(chain.request())
                })
            }.build()
            val provider = DeepSeekNativeProvider({ "synthetic-only" }, client = observed)
            val error = runCatching {
                kotlinx.coroutines.withContext(org.ecangi.agent.iaaa.promises.PromiseMailRead) {
                    provider.complete(JSONArray(), JSONArray(), "none")
                }
            }.exceptionOrNull()
            assertEquals(1, seen.size)
            assertTrue(error is IOException)
            assertEquals(true, singleWrite.get())
        } finally {
            DeepSeekNativeProvider.preferred = saved
            DeepSeekNativeProvider.fellBackAt = previousFallback
        }
    }

    @Test fun revokedPromiseAdmissionNeverReachesModelTransportAndFreshAdmissionDoes() = runBlocking {
        val request = AtomicReference<JSONObject>()
        val listener = object : okhttp3.EventListener() {
            var revoke = false
            var active = true
            override fun callStart(call: okhttp3.Call) {
                if (revoke) active = false
            }
        }
        val client = fakeResponse("stop", request).newBuilder().eventListener(listener).build()
        val provider = DeepSeekNativeProvider({ "synthetic-only" }, client = client)
        suspend fun extract() = kotlinx.coroutines.withContext(
            org.ecangi.agent.iaaa.promises.PromiseMailRead +
                org.ecangi.agent.iaaa.composio.PromiseGmailRun {
                    if (!listener.active) throw kotlinx.coroutines.CancellationException("revoked fixture")
                }
        ) { provider.complete(JSONArray(), JSONArray(), "none") }

        listener.revoke = true
        val failure = runCatching { extract() }.exceptionOrNull()
        assertEquals("revoked requests cannot enter the model HTTP chain", null, request.get())
        assertTrue(failure is kotlinx.coroutines.CancellationException)

        listener.revoke = false
        listener.active = true
        assertEquals("[]", extract().content)
        assertTrue(request.get() != null)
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

    @Test fun unknownModelDetectionNeedsTheWordModel() {
        assertTrue(DeepSeekNativeProvider.isUnknownModel(400, "Model Not Exist"))
        assertTrue(DeepSeekNativeProvider.isUnknownModel(400, "unknown parameter: thinking"))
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

    /** Owner's request, Dec 11 2026: depth only when the model asked for it, on the strongest model, thinking on. */
    @Test fun deepThinkingUsesTheStrongModelWithThinkingAndKeepsEarlierToolTurnsValid() = runBlocking {
        val request = AtomicReference<JSONObject>()
        val history = JSONArray().put(JSONObject().put("role", "assistant").put("content", JSONObject.NULL)
            .put("tool_calls", JSONArray().put(JSONObject().put("id", "c1").put("type", "function")
                .put("function", JSONObject().put("name", "think_deeply").put("arguments", "{}")))))
        val state = org.ecangi.agent.iaaa.cognitive.DeepThinking().also { it.escalate("compare two plans") }
        kotlinx.coroutines.withContext(state) {
            DeepSeekNativeProvider({ "test-key" }, client = fakeResponse("stop", request)).complete(history,
                JSONArray(), "none")
        }
        assertEquals("deepseek-v4-pro", request.get().getString("model"))
        assertEquals("enabled", request.get().getJSONObject("thinking").getString("type"))
        assertEquals("high", request.get().getString("reasoning_effort"))
        assertEquals("", request.get().getJSONArray("messages").getJSONObject(0).getString("reasoning_content"))
    }

    @Test fun aFailedDeepCallFallsBackToTheFastPath() = runBlocking {
        val seen = mutableListOf<JSONObject>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val buffer = Buffer(); chain.request().body!!.writeTo(buffer); val body = JSONObject(buffer.readUtf8());
                seen += body
            val deep = body.optJSONObject("thinking")?.optString("type") == "enabled"
            val ok = JSONObject().put("choices", JSONArray().put(JSONObject().put("finish_reason", "stop")
                .put("message", JSONObject().put("content", "fast answer"))))
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(
                if (deep) 503 else 200).message("x")
                .body((if (deep) "busy" else ok.toString()).toResponseBody("application/json".toMediaType())).build()
        }.build()
        DeepSeekNativeProvider.preferred = 0
        val state = org.ecangi.agent.iaaa.cognitive.DeepThinking().also { it.escalate("hard") }
        val turn = kotlinx.coroutines.withContext(state) {
            DeepSeekNativeProvider({ "test-key" }, client = client).complete(JSONArray(), JSONArray(), "none")
        }
        assertEquals("fast answer", turn.content)
        assertEquals("disabled", seen.last().getJSONObject("thinking").getString("type"))
        val registry = org.ecangi.agent.iaaa.selfcheck.AuditRuleRegistry
        for (advertisesDeep in listOf(false, true)) {
            val proof = org.ecangi.agent.iaaa.selfcheck.AuditRuleRegistry.Proof.ResearchLevel(state.achieved,
                advertisesDeep)
            val verdict = registry.evaluate(31, org.ecangi.agent.iaaa.selfcheck.AuditRuleRegistry.Case(
                setOf(org.ecangi.agent.iaaa.selfcheck.AuditRuleRegistry.When.RESEARCH), true, proof)).verdict
            assertEquals(if (advertisesDeep) org.ecangi.agent.iaaa.selfcheck.AuditDecision.Verdict.FAIL
                else org.ecangi.agent.iaaa.selfcheck.AuditDecision.Verdict.PASS, verdict)
        }
    }
    @Test fun auditDoesNotReachAnUnmeteredModelTransport() = runBlocking {
        var requests = 0
        val session = org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary.Session()
        val client = OkHttpClient.Builder().addInterceptor {
            requests++
            throw IOException("fake interceptor must not be reached")
        }.build()
        val provider = DeepSeekNativeProvider({ "only-a-test-fixture" }, client = client)
        val failure = runCatching {
            kotlinx.coroutines.withContext(session) { provider.complete(JSONArray(), JSONArray(), "none") }
        }.exceptionOrNull()
        assertTrue(failure is org.ecangi.agent.iaaa.spend.SpendMeter.BudgetReached)
        assertEquals(0, requests)
    }

    /** A reply without words is no words; it must never be told to him as the word "null". */
    @Test fun aReplyWithoutWordsIsNotTheWordNull() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val call = JSONObject().put("id", "c").put("type", "function")
                .put("function", JSONObject().put("name", "get_time").put("arguments", "{}"))
            val message = JSONObject().put("content", JSONObject.NULL).put("tool_calls", JSONArray().put(call))
            val body = JSONObject().put("choices", JSONArray().put(JSONObject().put("finish_reason", "tool_calls")
                .put("message", message)))
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toString().toResponseBody("application/json".toMediaType())).build()
        }.build()
        val turn = DeepSeekNativeProvider({ "test-key" }, client = client).complete(JSONArray(), JSONArray(), "auto")
        assertEquals(null, turn.content)
        assertEquals("get_time", turn.toolCalls.single().name)
    }
}
