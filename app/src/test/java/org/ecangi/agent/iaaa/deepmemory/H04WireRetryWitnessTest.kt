package org.ecangi.agent.iaaa.deepmemory

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.ecangi.agent.iaaa.DeepSeekNativeProvider
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.ask
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

class H04WireRetryWitnessTest {
    @Test fun stableFallbackKeepsOriginalMemory() { runBlocking { runCase(fallback = true, revoke = false) } }
    @Test fun revokedBetweenInternalFallbackAttemptsBlocksSecondBody() {
        runBlocking { runCase(fallback = true, revoke = true) }
    }
    @Test fun revokedAfterQueueBeforeBodyWriteBlocksBytes() {
        runBlocking { runCase(fallback = false, revoke = true) }
    }

    private suspend fun runCase(fallback: Boolean, revoke: Boolean) {
        val generation = AtomicLong(1)
        val permit = MemorySwitch.Permit { generation.get() == 1L }
        val fence = MemoryReplayFence(permit)
        val marker = "synthetic ORCHID project preference"
        val memory = JSONObject().put("role", "system").put("content", marker)
        fence.initial(memory)
        val messages = JSONArray().put(JSONObject().put("role", "user").put("content", "synthetic question")).put(
            memory)
        val sent = CopyOnWriteArrayList<String>()
        val reply = """{"choices":[{"finish_reason":"stop","message":{"content":"synthetic answer"}}]}"""
        val client = OkHttpClient.Builder().dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = throw AssertionError("Unexpected DNS")
        }).addInterceptor { chain ->
            if (!fallback && revoke) generation.incrementAndGet()
            sent += Buffer().also { chain.request().body!!.writeTo(it) }.readUtf8()
            val first = fallback && sent.size == 1
            if (first && revoke) generation.incrementAndGet()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(if (first) 400 else 200).message("Synthetic")
                .body((if (first) """{"error":"unknown model"}""" else reply).toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        val preferred = DeepSeekNativeProvider.preferred
        val fellBackAt = DeepSeekNativeProvider.fellBackAt
        try {
            DeepSeekNativeProvider.preferred = 0
            DeepSeekNativeProvider.fellBackAt = 0L
            val provider = DeepSeekNativeProvider({ "synthetic-only" }, listOf("deepseek-flash", "deepseek-chat"),
                client)
            val outcome = runCatching { withContext(permit + fence) { provider.ask(messages) } }
            println("fallback=$fallback revoke=$revoke requests=${sent.size} markers=${sent.count { marker in it }} result=${if (outcome.isSuccess) "success" else outcome.exceptionOrNull()!!.javaClass.simpleName}")
            when {
                !revoke -> { assertTrue(outcome.isSuccess); assertEquals(2, sent.size)
                    assertTrue(sent.all { marker in it }) }
                fallback -> { assertTrue(outcome.exceptionOrNull() is ProviderFailure.Unavailable)
                    assertEquals(1, sent.size); assertTrue(marker in sent.single()) }
                else -> { assertTrue(outcome.exceptionOrNull() is ProviderFailure.Unavailable)
                    assertTrue(sent.isEmpty()) }
            }
        } finally {
            DeepSeekNativeProvider.preferred = preferred
            DeepSeekNativeProvider.fellBackAt = fellBackAt
            client.dispatcher.executorService.shutdownNow()
            client.connectionPool.evictAll()
        }
    }
}
