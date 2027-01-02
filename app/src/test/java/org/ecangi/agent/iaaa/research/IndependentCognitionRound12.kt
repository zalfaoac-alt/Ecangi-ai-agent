package org.ecangi.agent.iaaa.research
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.cognitive.DeepThinking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
class IndependentCognitionRound12 {
 private fun page(id:String,url:String,text:String,code:Any=200)=ToolExecutionRecord(id,"read_web_page",true,
   JSONObject().put("url",url).put("text",text).put("httpCode",code).put("success",true).put("sourceId","s$id")
       .toString())
 private fun counter()=ToolExecutionRecord("q","web_search",true,"""{"results":[]}""",purpose="counter")
 @Test fun observedResearchCompletionMustBeOrderInvariant(){
    val a=page("1","https://a.invalid/x","original A")
    val updatedA=page("2","https://a.invalid/x","shared text")
    val b=page("3","https://b.invalid/x","shared text")
    val c=page("4","https://c.invalid/x","unique C")
    val d=page("5","https://d.invalid/x","unique D")
    val first=DeepResearchGate.assess(listOf(a,updatedA,b,c,d,counter()))
    val second=DeepResearchGate.assess(listOf(a,b,updatedA,c,d,counter()))
    println("same records reordered: " +
        "first=${first.distinctPages}/${first.status}, second=${second.distinctPages}/${second.status}")
    assertEquals("A completion proof cannot depend solely on ordering of identical observation " +
        "set",first.status,second.status)
 }
 @Test fun fractionalHttpCodeCannotQualifyAsReadSourceEvidence(){
    val malformed=page("1","https://a.invalid/x","fiction",200.9)
    val evidence=DeepResearchGate.assess(listOf(malformed))
    println("fractional HTTP code counted pages=${evidence.distinctPages}")
    assertEquals(0,evidence.distinctPages)
 }
 @Test fun structuredPlannerCannotCoerceObjectOrNumberIntoSearchQuery(){
    val raw="""{"queries":[{"query":{"not":"string"},"goal":"fiction"},{"query":123,"goal":"fiction"}]}"""
    val queries=DeepResearchPrompts.typedQueries(raw)
    println("malformed search plans parsed=${queries.map{it.text}}")
    assertTrue("Invalid typed plan must not become executable query",queries.isEmpty())
 }
 @Test fun emptyDeepReplyCannotMarkDepthCompleted(){
    val route=DeepThinking();route.escalate("synthetic deep task")
    val accepted=route.accepts(ModelTurn(null,emptyList(),null,"stop"))
    println("empty reply accepted=$accepted achieved=${route.achieved}")
    assertNotEquals("An empty reply is not completed deep thinking",DeepThinking.DEEP,route.achieved)
 }
 @Test fun controlsFourGenuineDistinctAndTwoCuts(){
    val pages=(1..4).map{page(it.toString(),"https://p$it.invalid/x","unique $it")}
    val covered=DeepResearchGate.assess(pages+counter()).also{it.plan=DeepResearchGate.Coverage(2,emptyList())}
    assertEquals(DeepResearchGate.Status.COMPLETE,covered.status)
    assertEquals("pages alone prove nothing",DeepResearchGate.Status.PARTIAL,DeepResearchGate.assess(pages+counter())
        .status)
    val route=DeepThinking();route.escalate("synthetic")
    assertTrue(route.accepts(ModelTurn("incomplete",finishReason="length")))
    assertFalse(route.accepts(ModelTurn("incomplete",finishReason="length")))
    assertTrue(route.takeLastTry());assertFalse(route.takeLastTry())
 }
}
