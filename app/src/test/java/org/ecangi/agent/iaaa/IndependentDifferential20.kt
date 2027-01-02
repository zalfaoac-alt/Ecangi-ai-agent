package org.ecangi.agent.iaaa
import org.json.*
import org.junit.Test
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
class IndependentDifferential20 {
 private val id="123e4567-e89b-12d3-a456-426614174000"
 private val quote="The grant was 100 dollars."
 private fun verified(text:String)=AnalysisClaimChecker().verify(
     JSONArray().put(JSONObject().put("text",text).put("quote",quote).put("sourceId",id)),mapOf(id to quote)).single()
     .supported
 @Test fun addingAnUncitedClaimCannotLeaveLegacyFactVerified(){
  val clean=verified(quote);val mutated=verified("$quote The grant doubled.")
  println("clean=$clean mutation=$mutated")
  assertTrue(clean);assertFalse(mutated)
 }
}
