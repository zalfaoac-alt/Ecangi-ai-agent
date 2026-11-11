package org.ecangi.agent
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
class ProviderRoutingPolicyBoundaryTest {
 @Test fun emptyConversationUsesTextRouting() {
  assertEquals(listOf("groq","deepseek","openrouter","gemini","cloudflare"),ProviderRoutingPolicy.order(JSONArray()))
 }
 @Test fun imageMarkerRequiresVisionProvider() {
  val turns=JSONArray().put(JSONObject().put("content","Analyze [IGNACIO_IMAGE_JPEG_BASE64]"))
  assertEquals(listOf("gemini"),ProviderRoutingPolicy.order(turns))
 }
 @Test fun videoMarkerRequiresVisionProvider() {
  assertEquals(listOf("gemini"),ProviderRoutingPolicy.order(JSONArray().put(JSONObject().put("content","[IGNACIO_VIDEO_FRAME]"))))
 }
 @Test fun missingContentDoesNotTriggerVision() {
  val turns=JSONArray().put(JSONObject()).put(JSONObject().put("content","ordinary text"))
  assertEquals("groq",ProviderRoutingPolicy.order(turns).first())
 }
 @Test fun validFinalResponse() {
  assertTrue(ProviderRoutingPolicy.isAgentResponseValid("""{"type":"final","answer":"Completed"}"""))
  assertTrue(ProviderRoutingPolicy.isAgentResponseValid("""{"type":"final","answer":""}"""))
 }
 @Test fun invalidFinalResponses() {
  listOf("""{"type":"final"}""","""{"type":"final","answer":null}""","""{"type":"final","answer":123}""","""{"type":"final","answer":{}}""").forEach {
   assertFalse(ProviderRoutingPolicy.isAgentResponseValid(it))
  }
 }
 @Test fun toolResponseRequiresArgumentsObject() {
  assertTrue(ProviderRoutingPolicy.isAgentResponseValid("""{"type":"tool","tool":"clock","arguments":{}}"""))
  assertFalse(ProviderRoutingPolicy.isAgentResponseValid("""{"type":"tool","tool":"clock"}"""))
  assertFalse(ProviderRoutingPolicy.isAgentResponseValid("""{"type":"tool","tool":" ","arguments":{}}"""))
  assertFalse(ProviderRoutingPolicy.isAgentResponseValid("""{"type":"tool","tool":"clock","arguments":[]}"""))
 }
 @Test fun malformedJsonFailsClosed() {
  listOf("","not json","{","[]","""{"type":"unknown","answer":"hello"}""").forEach {
   assertFalse(ProviderRoutingPolicy.isAgentResponseValid(it))
  }
 }
}