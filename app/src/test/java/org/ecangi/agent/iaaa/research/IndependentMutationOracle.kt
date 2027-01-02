package org.ecangi.agent.iaaa.research
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
class IndependentMutationOracle {
 private fun page(i:Int,transport:Boolean=true,err:Boolean=false)=ToolExecutionRecord(
     "p$i","read_web_page",true,JSONObject().put("url","https://synthetic$i.example/page").put(
     "text","Synthetic body distinct $i").put("sourceId","s$i").put("success",true).put("httpCode",200)
     .apply{if(err)put("error","synthetic failure")}.toString(),transportSuccess=transport)
 private fun counter(p:String?)=ToolExecutionRecord("q","web_search",true,"""{"results":[]}""",purpose=p)
 private val whole=DeepResearchGate.Coverage(2,emptyList())
 private fun status(r:List<ToolExecutionRecord>,c:DeepResearchGate.Coverage?=whole)=DeepResearchGate.assess(r)
     .also{it.plan=c}.status
 @Test fun anOpenPartCannotComplete(){assertNotEquals(DeepResearchGate.Status.COMPLETE,status(
     (1..9).map{page(it)}+counter("counter"),DeepResearchGate.Coverage(2,listOf("who"))))}
 @Test fun missingTransportCannotComplete(){assertNotEquals(DeepResearchGate.Status.COMPLETE,status(
     listOf(page(4,false),counter("counter"))))}
 @Test fun explicitPageErrorCannotComplete(){assertNotEquals(
     DeepResearchGate.Status.COMPLETE,status(listOf(page(4,err=true),counter("counter"))))}
 @Test fun pagesWithoutAPlanCannotComplete(){assertNotEquals(
     DeepResearchGate.Status.COMPLETE,status((1..4).map{page(it)}+counter("counter"),null))}
 @Test fun positiveControl(){assertEquals(DeepResearchGate.Status.COMPLETE,status((1..2).map{page(it)}))}
}
