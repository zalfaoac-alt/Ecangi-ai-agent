package org.ecangi.agent.iaaa.research
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
class IndependentMutationOracle {
 private fun page(i:Int,transport:Boolean=true,err:Boolean=false)=ToolExecutionRecord("p$i","read_web_page",true,JSONObject().put("url","https://synthetic$i.example/page").put("text","Synthetic body distinct $i").put("sourceId","s$i").put("success",true).put("httpCode",200).apply{if(err)put("error","synthetic failure")}.toString(),transportSuccess=transport)
 private fun counter(p:String?)=ToolExecutionRecord("q","web_search",true,"""{"results":[]}""",purpose=p)
 @Test fun threePagesCannotComplete(){assertNotEquals(DeepResearchGate.Status.COMPLETE,DeepResearchGate.assess((1..3).map{page(it)}+counter("counter")).status)}
 @Test fun missingTransportCannotComplete(){assertNotEquals(DeepResearchGate.Status.COMPLETE,DeepResearchGate.assess((1..3).map{page(it)}+page(4,false)+counter("counter")).status)}
 @Test fun explicitPageErrorCannotComplete(){assertNotEquals(DeepResearchGate.Status.COMPLETE,DeepResearchGate.assess((1..3).map{page(it)}+page(4,err=true)+counter("counter")).status)}
 @Test fun unlabelledSearchCannotComplete(){assertNotEquals(DeepResearchGate.Status.COMPLETE,DeepResearchGate.assess((1..4).map{page(it)}+counter(null)).status)}
 @Test fun positiveControl(){assertEquals(DeepResearchGate.Status.COMPLETE,DeepResearchGate.assess((1..4).map{page(it)}+counter("counter")).status)}
}
