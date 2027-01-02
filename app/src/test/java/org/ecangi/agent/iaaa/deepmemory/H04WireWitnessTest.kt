package org.ecangi.agent.iaaa.deepmemory
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.Interceptor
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean
class H04WireWitnessTest {
    private enum class Timing { KEEP, BEFORE_GATE, IN_KEY_CALLBACK }
    @Test fun controlCurrentPermissionPreservesMarker() { runBlocking { checkCase(Timing.KEEP) } }
    @Test fun controlRevokedBeforeGateWithholdsMarker() { runBlocking { checkCase(Timing.BEFORE_GATE) } }
    @Test fun revokedAfterProjectionBeforeAdapterBodyMustNotLeave() {
        runBlocking { checkCase(Timing.IN_KEY_CALLBACK) } }
    private suspend fun checkCase(timing:Timing) {
        val enabled=AtomicBoolean(true)
        val permit=MemorySwitch.Permit{enabled.get()}
        val fence=MemoryReplayFence(permit)
        val marker="synthetic ORCHID project preference"
        val memory=JSONObject().put("role","system").put("content",marker)
        fence.initial(memory)
        val messages=JSONArray().put(JSONObject().put("role","user").put("content","normal synthetic question")).put(
            memory)
        val sent=java.util.concurrent.CopyOnWriteArrayList<String>()
        val reply="""{"choices":[{"finish_reason":"stop","message":{"content":"synthetic answer"}}]}"""
        val keyRequested=AtomicBoolean(false)
        val client=OkHttpClient.Builder().dns(object:okhttp3.Dns {
            override fun lookup(hostname:String):List<java.net.InetAddress> = throw AssertionError(
            "Unexpected real DNS call") })
            .addInterceptor(Interceptor{chain->
                // Returning interceptor, never proceeds to DNS or wire.
                sent+=Buffer().also{chain.request().body!!.writeTo(it)}.readUtf8()
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200)
                    .message("OK").body(reply.toResponseBody("application/json".toMediaType())).build()
            }).build()
        val preferred = DeepSeekNativeProvider.preferred
        val fellBackAt = DeepSeekNativeProvider.fellBackAt
        try{
            DeepSeekNativeProvider.preferred = 0
            DeepSeekNativeProvider.fellBackAt = 0L
            val provider=DeepSeekNativeProvider({
                keyRequested.set(true)
                if(timing==Timing.IN_KEY_CALLBACK) enabled.set(false)
                "synthetic-only"
            },listOf("deepseek-flash"),client)
            if(timing==Timing.BEFORE_GATE) enabled.set(false)
            val result=runCatching{withContext(permit+fence){provider.ask(messages)}}
            val markerSent=sent.any{marker in it}
            println("TIMING=${timing.name} key=${keyRequested.get()} requests=${sent.size} marker=$markerSent result=${if(result.isSuccess)"success" else result.exceptionOrNull()!!.javaClass.simpleName}")
            assertTrue(keyRequested.get())
            assertTrue(result.isSuccess || result.exceptionOrNull() is ProviderFailure.Unavailable)
            if(timing==Timing.KEEP){assertTrue(result.isSuccess);assertEquals(1,sent.size);assertTrue(markerSent)}
            else assertFalse("revoked memory marker must never enter adapter's outgoing request",markerSent)
        } finally {
            DeepSeekNativeProvider.preferred = preferred
            DeepSeekNativeProvider.fellBackAt = fellBackAt
            client.dispatcher.executorService.shutdownNow()
            client.connectionPool.evictAll()
        }
    }
}
