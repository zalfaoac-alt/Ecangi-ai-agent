package org.ecangi.agent.iaaa

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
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
}
