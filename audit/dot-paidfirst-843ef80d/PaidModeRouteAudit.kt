package org.ecangi.agent.iaaa.provider
import org.ecangi.agent.iaaa.*
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.*
class PaidModeRouteAudit{
 private fun model(f:()->ModelTurn)=object:LLMProvider{override suspend fun complete(messages:JSONArray,tools:JSONArray,toolChoice:String)=f()}
 @Test fun autoFailureWithoutQualifiedFreeCannotDispatchToSecondPaidProvider()=runBlocking<Unit>{
  var paidCalls=0
  val p=GeminiFallbackProvider(model{throw java.io.IOException("DeepSeek HTTP 402: Insufficient Balance")},{error("no Gemini")},{false},
    BackupRoute("second paid",true,model{paidCalls++;ModelTurn("charged")}),{true})
  p.paidFirst=PaidFirstRoute({true},{emptyList()},{"no qualified free"})
  runCatching{p.complete(JSONArray().put(JSONObject().put("role","user").put("content","synthetic question")),JSONArray(),"none")}
  assertEquals("Auto permits only the designated paid primary then verified free",0,paidCalls)
 }
 @Test fun autoUnknownPaidOutcomeCannotDispatchToSecondPaidProvider()=runBlocking<Unit>{
  var paidCalls=0
  val p=GeminiFallbackProvider(model{throw java.io.IOException("synthetic lost paid HTTP response")},{error("no Gemini")},{false},
    BackupRoute("second paid",true,model{paidCalls++;ModelTurn("charged")}),{true})
  p.paidFirst=PaidFirstRoute({true},{emptyList()},{"no qualified free"})
  repeat(3){runCatching{p.complete(JSONArray().put(JSONObject().put("role","user").put("content","synthetic question")),JSONArray(),"none")}}
  assertEquals("Unknown cost is not approval for a different paid provider",0,paidCalls)
 }

 @Test fun revokingFreeCandidateDuringResponseMustNotFallThroughToLegacyPaid()=runBlocking<Unit>{
  var paidCalls=0
  var allowed=true
  val p=GeminiFallbackProvider(model{throw java.io.IOException("DeepSeek HTTP 402")},{error("no Gemini")},{false},
    BackupRoute("second paid",true,model{paidCalls++;ModelTurn("charged")}),{true})
  val free=FreeFirstRoute.Candidate("free",{allowed},model{allowed=false;ModelTurn("synthetic free response")},authorized={allowed})
  p.paidFirst=PaidFirstRoute({true},{listOf(free)},{"authorization not current"})
  runCatching{p.complete(JSONArray().put(JSONObject().put("role","user").put("content","synthetic question")),JSONArray(),"none")}
  assertEquals("Revoked authority is terminal rather than an outage/fallback permission",0,paidCalls)
 }
}
