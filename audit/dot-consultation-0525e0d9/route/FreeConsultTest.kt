package org.ecangi.agent.iaaa.provider
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
class FreeConsultTest {
 private fun candidate(name:String,paid:Boolean,provider:LLMProvider)=FreeFirstRoute.Candidate(name,{true},provider,FreeFirstRoute.Routing(name,paid=paid,dynamic=true))
 private fun fake(answer:()->ModelTurn)=object:LLMProvider{override suspend fun complete(m:JSONArray,t:JSONArray,c:String)=answer()}
 private suspend fun runCase(response:MockResponse, expectFallback:Boolean) {
   MockWebServer().use { server ->
     server.enqueue(response)
     val model=checkNotNull(BackupModel.of("OpenRouter","https://openrouter.ai/api/v1","v/m:free","0","0"))
     val client=OkHttpClient.Builder().addInterceptor{chain->val req=chain.request();chain.proceed(req.newBuilder().url(server.url(req.url.encodedPath)).build())}.build()
     val first=OpenAiCompatibleProvider(model,"synthetic",object:ModelMeter{override fun before()=Unit;override fun after(micros:Long?)=Unit},client,OpenAiCompatibleProvider.BillingGuard(freeOnly=true,strictDynamic=true))
     var free=0;var paid=0
     val r=DynamicProviderRoute({true},{true},{listOf(candidate("first",false,first),candidate("second",false,fake{free++;ModelTurn("second")}),candidate("paid",true,fake{paid++;ModelTurn("paid")}))},{"none"})
     val outcome=runCatching{r.attempt(JSONArray().put(JSONObject().put("role","user").put("content","synthetic")),JSONArray(),"auto")}
     assertEquals(1,server.requestCount)
     if(expectFallback) {assertEquals("second",outcome.getOrThrow()?.content);assertEquals(1,free)}
     else {assertTrue(outcome.isFailure);assertEquals(0,free)}
     assertEquals(0,paid)
   }
 }
 @Test fun http503SwitchesToNextVerifiedFree()=runBlocking{runCase(MockResponse().setResponseCode(503).setBody("""{"error":{"code":503}}"""),true)}
 @Test fun malformedJsonShapeSwitchesToNextVerifiedFree()=runBlocking{runCase(MockResponse().setBody("""{"unexpected":"shape"}"""),true)}
 @Test fun actualRefusalDoesNotSwitchProvider()=runBlocking{runCase(MockResponse().setResponseCode(403).setBody("""{"error":{"code":403}}"""),false)}
}
