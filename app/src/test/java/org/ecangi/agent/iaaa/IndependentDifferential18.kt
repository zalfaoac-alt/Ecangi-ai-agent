package org.ecangi.agent.iaaa
import org.json.*
import org.junit.Test
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import java.math.BigInteger
class IndependentDifferential18 {
 private val id="123e4567-e89b-12d3-a456-426614174000"
 private val quote="The inventory contains 1000000000000000 units."
 private fun result(value:Long)=AnalysisClaimChecker().verify(
     JSONArray().put(JSONObject().put("type","fact").put("text",quote).put("quote",quote).put("sourceId",id)).put(
     JSONObject().put("type","calc").put("expression","1000000000000000+100").put("result",value)),mapOf(id to quote))
 @Test fun largeIntegerWrongByNearlyMillionCannotBeCalledVerified(){
  val exact=BigInteger("1000000000000000").add(BigInteger("100")).longValueExact()
  val good=result(exact);val wrong=result(exact+999999)
  println("exact=$exact supported=${good.map{it.supported}} wrong=${wrong.map{it.supported}}")
  assertTrue(good[0].supported);assertTrue(good[1].supported);assertFalse(wrong[1].supported)
 }
}
