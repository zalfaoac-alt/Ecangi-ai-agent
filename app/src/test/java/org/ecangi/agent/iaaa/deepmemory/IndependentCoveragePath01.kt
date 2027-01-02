package org.ecangi.agent.iaaa.deepmemory
import org.junit.Test
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
class IndependentCoveragePath01 {
 private fun fact(id:String,text:String)=FactStore.Fact(
     id,text,FactStore.Kind.FACT,1,2,status=FactStore.Status.CONFIRMED,slot="city",source="owner")
 @Test fun aHiddenConflictPartnerIsNeverLeakedButMissingEvidenceMustBeExplicit(){
  val shown=fact("visible","The synthetic owner lives in Sidon")
  val hidden=fact("restricted","Private synthetic city Tyre").copy(sensitive=true)
  val res=KnowledgeAuthority.Resolution(listOf(shown,hidden),emptyList(),listOf(listOf(shown,hidden)),emptyMap())
  val result=MemorySearch.rank(
      "Sidon",listOf(MemorySearch.Item(MemorySearch.Kind.FACT,shown.text,"fact:visible")),listOf(
      shown),res,KnowledgeAuthority.Health())
  println("outcome=${result.outcome}; disclosed=${result.hits.map{it.ref}} gap=${result.unreadable}")
  assertEquals(listOf("fact:visible"),result.hits.map{it.ref});assertFalse(
      result.toString().contains("Private synthetic city"))
  assertTrue("Restricted conflicting evidence must be explicitly marked " +
      "absent",KnowledgeAuthority.UNDISCLOSED in result.unreadable)
  assertTrue(KnowledgeAuthority.status(result.outcome,KnowledgeAuthority.Health(unreadable=result.unreadable)).contains(
      "not shown"))
 }
 @Test fun visibleBothAreReturnedAndNoGapClaimed(){
  val a=fact("a","The synthetic owner lives in Sidon");val b=fact("b","The synthetic owner lives in Tyre")
  val r=KnowledgeAuthority.Resolution(listOf(a,b),emptyList(),listOf(listOf(a,b)),emptyMap())
  val result=MemorySearch.rank("Sidon",listOf(MemorySearch.Item(MemorySearch.Kind.FACT,a.text,"fact:a")),listOf(
      a,b),r,KnowledgeAuthority.Health())
  assertEquals(setOf("fact:a","fact:b"),result.hits.map{it.ref}.toSet());assertTrue(result.unreadable.isEmpty())
 }
}
