package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.ProviderFailure
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SwitchTrustAuditTest {
    private fun candidate(name:String, paid:Boolean, provider:LLMProvider) =
        FreeFirstRoute.Candidate(name,{true},provider,FreeFirstRoute.Routing(name,paid=paid,dynamic=true))
    private fun fake(answer:()->ModelTurn) = object:LLMProvider {
        override suspend fun complete(messages:JSONArray, tools:JSONArray, toolChoice:String) = answer()
    }
    @Test fun metered503WithUnknownCostMustNotDispatchAnotherPaidProvider() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(503).setBody("""{"error":{"code":503}}"""))
            val costs=mutableListOf<Long?>()
            val model=checkNotNull(BackupModel.of("first","https://first.example/v1","a","1","2"))
            val client=OkHttpClient.Builder().addInterceptor{chain->
                val request=chain.request()
                chain.proceed(request.newBuilder().url(server.url(request.url.encodedPath)).build())
            }.build()
            val first=OpenAiCompatibleProvider(model,"synthetic",object:ModelMeter {
                override fun before()=Unit
                override fun after(micros:Long?) { costs += micros }
            },client,OpenAiCompatibleProvider.BillingGuard(strictDynamic=true))
            var next=0
            val second=fake{next++;ModelTurn("second paid turn")}
            val route=DynamicProviderRoute({true},{true},
                {listOf(candidate("first",true,first),candidate("second",true,second))},{"none"})
            val result=runCatching { route.attempt(
                JSONArray().put(JSONObject().put("role","user").put("content","hi")),JSONArray(),"auto") }
            assertEquals("actual first HTTP request",1,server.requestCount)
            assertEquals("first paid request outcome and cost unknown",listOf<Long?>(null),costs)
            assertEquals("must not dispatch another paid service while first outcome uncertain",0,next)
            assertTrue(result.isFailure)
        }
    }
    @Test fun failureOfFreeBillingProofDoesNotMeanFreeQuotaExhaustion() = runBlocking {
        var paidCalls=0
        val first=fake{throw ProviderNotDispatched("Free provider key no longer has verified zero spend cap.")}
        val second=fake{paidCalls++;ModelTurn("paid")}
        val route=DynamicProviderRoute({true},{true},
                {listOf(candidate("first",false,first),candidate("second",true,second))},{"none"})
        runCatching{route.attempt(JSONArray(),JSONArray(),"auto")}
        assertEquals("no paid escalation without genuine exhaustion",0,paidCalls)
    }
}
