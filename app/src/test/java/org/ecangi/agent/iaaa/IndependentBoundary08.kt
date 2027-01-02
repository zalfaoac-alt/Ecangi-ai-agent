package org.ecangi.agent.iaaa
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
class IndependentBoundary08{
 private val checker=SourceSupportChecker()
 private val id="123e4567-e89b-12d3-a456-426614174000"
 private fun verify(text:String,page:String)=checker.check(SentenceSourceLinker.Sentence(
     text,listOf(id),"LINKED",null),mapOf(id to page))
 @Test fun alternateLegacyPathCannotCutNumericTokens(){
  val cases=listOf("000 dollars for this period." to "The grant was 5\u202f000 dollars for this period.",
    "4500 dollars were lost." to "−4500 dollars were lost.",
    "The average was 12" to "The average was 12.75 percent.",
    "500 dollars were paid." to "1,500 dollars were paid.")
  val statuses=cases.map{verify(it.first,it.second).status}
  println("alternate legacy quote statuses=$statuses")
  assertTrue(statuses.all{it=="UNSUPPORTED"})
 }
 @Test fun genuineFullNumericStatementStillSupported(){
  assertEquals("SUPPORTED",verify("The amount was 5\u202f000 dollars.","The amount was 5\u202f000 dollars.").status)
 }
}
