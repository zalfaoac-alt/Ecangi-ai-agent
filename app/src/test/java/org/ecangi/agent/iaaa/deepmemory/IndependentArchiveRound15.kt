package org.ecangi.agent.iaaa.deepmemory
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
class IndependentArchiveRound15 {
 private fun chat(id:String,n:Int,word:String,b:Long=10L):ChatSession {
  val m=(1..n).flatMap { i->listOf(ChatMessage("user","$word synthetic item $i",b+2*i),ChatMessage(
      "assistant","ok",b+2*i+1)) }
  return ChatSession(id,id,m,m.last().timestamp)
 }
 @Test fun oneLargeConversationMustRespectBatchBound(){
  val index=FakeArchive();val large=chat("large",4001,"quasar")
  val complete=ArchiveSearch.sync(listOf(large),index)
  println("first batch count=${index.count()} complete=$complete")
  assertTrue("Documented one batch max 4000",index.count()<=4000)
 }
 @Test fun scopedSearchMustNotLoseOnlyRelevantRowBehindForeignCandidates(){
  val index=FakeArchive();val foreign=chat("foreign",301,"quasar budget")
  val target=chat("target",1,"quasar budget",10000)
  val filler=chat("filler",900,"unrelated",20000)
  assertTrue(ArchiveSearch.sync(listOf(foreign,target,filler),index))
  val scope=listOf(target,filler)
  val result=ArchiveSearch.past(scope,"quasar budget",emptySet(),index)
  val control=ArchiveSearch.past(scope,"quasar budget",emptySet(),FakeArchive())
  println("shared result=$result isolated control=$control")
  assertTrue(control!!.any{it.contains("chat:target:")})
  assertTrue("Candidate budget must apply after scope filtering or report " +
      "incompleteness",result==null||result.any{it.contains("chat:target:")})
 }
 @Test fun currentWindowMustNotStarveOlderMatchingRow(){
  val index=FakeArchive();val current=chat("current",301,"quasar budget")
  val target=chat("target",1,"quasar budget",10000);val filler=chat("filler",900,"unrelated",20000)
  val all=listOf(current,target,filler)
  val result=ArchiveSearch.past(all,"quasar budget",current.messages.map{it.timestamp}.toSet(),index)
  println("after current exclusion=$result")
  assertTrue("Older matching row excluded by overfull current candidate window",result==null||result.any{it.contains(
      "chat:target:")})
 }
 @Test fun normalSmallBatchControl(){
  val index=FakeArchive();val target=chat("target",1,"quasar budget",10000);val filler=chat(
      "filler",100,"unrelated",20000)
  assertTrue(ArchiveSearch.sync(listOf(target,filler),index));assertEquals(101,index.count().toInt())
  assertTrue(ArchiveSearch.past(listOf(target,filler),"quasar budget",emptySet(),index)!!.any{it.contains(
      "chat:target:")})
 }

 @Test fun boundedChunkContinuationCompletesWithoutSkippingTail(){
  val index=FakeArchive();val large=chat("large",4001,"quasar")
  assertFalse(ArchiveSearch.sync(listOf(large),index))
  assertEquals(4000,index.count().toInt())
  assertTrue(ArchiveSearch.sync(listOf(large),index))
  assertEquals(4001,index.count().toInt())
  assertTrue(index.rows.keys.any{it.endsWith(":8012")})
 }
 @Test fun sameTimestampDistinctRowsMustNotBeSilentlyIndexedAsOne(){
  val first=ChatMessage("user","first synthetic",42)
  val second=ChatMessage("user","second synthetic",42)
  val chat=ChatSession("ambiguous","synthetic",listOf(first,ChatMessage("assistant","a",43),second,ChatMessage(
      "assistant","b",44)),44)
  val index=FakeArchive()
  assertFalse(ArchiveSearch.sync(listOf(chat),index))
  assertNull(ArchiveSearch.past(listOf(chat),"synthetic",emptySet(),index))
 }
}
