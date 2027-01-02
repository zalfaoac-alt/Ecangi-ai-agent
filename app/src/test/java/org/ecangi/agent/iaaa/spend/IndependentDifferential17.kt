package org.ecangi.agent.iaaa.spend
import java.math.BigDecimal
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.assertEquals
class IndependentDifferential17 {
 private val m="gemini-3.6-flash"
 private fun body(p:Any,c:Any,t:Any)=JSONObject().put("usageMetadata",JSONObject().put("promptTokenCount",p)
     .put("candidatesTokenCount",c).put("thoughtsTokenCount",t)).toString()
 @Test fun onlyNonnegativeIntegralTokenCountsAreValidAndOverflowIsUnknown(){
  val variants=listOf(body("5",2,0),body(2.8,2,0),body(5,-1,0),body(5,Long.MAX_VALUE,20))
  val improper=variants.map{GeminiMeter.costMicros(m,it)}
  println("malformed usage=$improper")
  assertEquals(listOf<Long?>(null,null,null,null),improper)
 }
 @Test fun normalCostsMatchIndependentDecimalCalculation(){
  val oracle=BigDecimal("1.50").multiply(BigDecimal(20)).add(BigDecimal("7.50").multiply(BigDecimal(8)))
      .longValueExact()
  assertEquals(oracle,GeminiMeter.costMicros(m,body(20,5,3)))
 }
}
