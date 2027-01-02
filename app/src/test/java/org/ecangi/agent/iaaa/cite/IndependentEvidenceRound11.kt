package org.ecangi.agent.iaaa.cite
import org.ecangi.agent.iaaa.SourceSupportChecker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
class IndependentEvidenceRound11 {
 private val checker=SourceSupportChecker()
 private fun verdict(page:String,claim:String,quote:String):CitedAnswerVerifier.Result =
   CitedAnswerVerifier.verify(CitedAnswerVerifier.Mode.RESEARCH,true,"$claim [1]",listOf(CitedAnswerVerifier.Citation(
       1,"s",quote)),
      object:CitedAnswerVerifier.QuoteCheck{
       override fun reasonOrNull(sourceId:String,quote:String)=checker.checkLiteralQuote(
           sourceId,quote,mapOf("s" to page)).reason
       override fun pageText(sourceId:String)=page
       override fun pageNumbers(sourceId:String)=NumberTokens.extract(page)
      })
 @Test fun uppercaseContinuationMustNotDropBindingCondition(){
   val quote="The fictional grant is officially approved"
   val page="$quote\nONLY IF independent review succeeds."
   val result=verdict(page,"$quote.",quote)
   println("upper-case continuation " +
       "bound=${result.validCitations[1]?.quote}, verdict=${result.segments.map{it.status}}")
   assertTrue("A line fold cannot omit operative " +
       "condition",result.segments.none{it.status==CitedAnswerVerifier.Status.SUPPORTED})
 }
 @Test fun boundedWideningCannotPretendClippedSentenceIsComplete(){
   val quote="the fictional benefit applies to all applicants."
   val page="If independent approval is obtained, "+"context ".repeat(100)+quote
   val partial=checker.sentencesOf(page,quote)!!
   assertFalse(partial.contains("If independent approval"))
   val result=verdict(page,partial,quote)
   println("clipped original chars=${page.length} expanded chars=${partial.length} containsCondition=${partial.contains("If independent approval")} statuses=${result.segments.map{it.status}}")
   assertTrue("Bounded fragment must never be promoted to whole-statement " +
       "support",result.segments.none{it.status==CitedAnswerVerifier.Status.SUPPORTED})
 }
 @Test fun narrowSpaceGroupingIsOneNumberNotAnIndependentQuote(){
   val page="The official grant amount was 5\u202f000 dollars for this period."
   val cut="000 dollars for this period."
   val result=checker.checkLiteralQuote("s",cut,mapOf("s" to page))
   println("cut grouped number: ${result.status}, reason=${result.reason}; original canonical figure=${NumberTokens.extract(page)}")
   assertEquals("UNSUPPORTED",result.status)
 }
 @Test fun syndicatedOverlapCannotBeHiddenByExtraQuoteFromFirstSite(){
   val shared="The grant amount is unchanged."
   val citations=mapOf(1 to listOf(CitedAnswerVerifier.Citation(1,"A",shared),CitedAnswerVerifier.Citation(
       1,"B",shared)),
       2 to listOf(CitedAnswerVerifier.Citation(2,"A","Another statement only from A.")))
   val r=CitedAnswerVerifier.Result(CitedAnswerVerifier.Mode.RESEARCH,emptyList(),emptyMap(),emptyMap(),bound=citations)
   val support=SourceGroups.support(r,mapOf("A" to "https://a.invalid/x","B" to "https://b.invalid/x"))
   println("shared quote A/B plus A-only quote, support=$support")
   assertNotEquals("Known overlapping text should remain disclosed even with additional " +
       "quote",SourceGroups.Support.SEVERAL,support)
 }
 @Test fun controlTrueWholeQuoteAndLowercaseCondition(){
   val q="The fictional grant is officially approved"
   assertEquals(CitedAnswerVerifier.Status.SUPPORTED,verdict("$q.","$q.",q).segments.first().status)
   assertNotEquals(CitedAnswerVerifier.Status.SUPPORTED,verdict("$q\nonly if independent review succeeds.","$q.",q)
       .segments.first().status)
 }
}
