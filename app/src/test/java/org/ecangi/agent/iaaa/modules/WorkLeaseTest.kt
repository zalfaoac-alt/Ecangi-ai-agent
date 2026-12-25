package org.ecangi.agent.iaaa.modules

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.DeepSeekNativeProvider
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.provider.BackupModel
import org.ecangi.agent.iaaa.provider.ModelMeter
import org.ecangi.agent.iaaa.provider.OpenAiCompatibleProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkLeaseTest {
    private var sent = 0
    private val client = okhttp3.OkHttpClient.Builder().addInterceptor { sent++; error("synthetic: nothing may leave") }
        .build()
    private val meter = object : ModelMeter {
        override fun before() = Unit
        override fun after(micros: Long?) = Unit
    }
    private val messages = JSONArray().put(JSONObject().put("role", "user").put("content", "hi"))

    private suspend fun failure(provider: LLMProvider) =
        runCatching { provider.complete(messages, JSONArray(), "auto") }.exceptionOrNull()

    @Test fun noRequestLeavesOnceTheWorkWasSwitchedOff() = runBlocking {
        val own = checkNotNull(BackupModel.of("own", "https://own.example/v1", "m", "1", "2"))
        for (provider in listOf(DeepSeekNativeProvider({ "dummy" }, client = client),
            OpenAiCompatibleProvider(own, "dummy", meter, client)))
            withContext(WorkLease { false }) { assertTrue(failure(provider) is CancellationException) }
        assertEquals(0, sent)
    }

    @Test fun workThatHoldsOrHasNoLeaseGoesOn() = runBlocking {
        WorkLease.require()
        withContext(WorkLease { true }) { WorkLease.require() }
    }
}
