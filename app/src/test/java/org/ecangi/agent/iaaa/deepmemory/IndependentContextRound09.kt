package org.ecangi.agent.iaaa.deepmemory
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.io.File
class IndependentContextRound09 {
 private fun chat(id:String,project:String,prefix:String,base:Long=100L):ChatSession {
   val msgs=(0..19).map { i->ChatMessage(if(i%2==0)"user" else "assistant","$prefix message $i",base+i) }
   return ChatSession(id,id,msgs,base+19,project=project)
 }
 @Test fun equalTimestampWindowsMustNotStitchAnotherProject(){
   val a=chat("A","Private","SYNTHETIC-A");val b=chat("B","Other","SYNTHETIC-B")
   val window=b.messages.takeLast(10)
   val reconstructed=DeepMemory.conversationOf(listOf(a,b),window)
   println("expected B history, actual first=${reconstructed.first().content} size=${reconstructed.size}")
   assertFalse("Timestamp-only match must not substitute another conversation",reconstructed.any{it.content.startsWith(
       "SYNTHETIC-A")})
 }
 @Test fun summaryKeyAndFilteredSearchMustNotExposeOtherProject(){
   val a=chat("A","Private","SYNTHETIC-A");val b=chat("B","Other","SYNTHETIC-B")
   val file=File(Files.createTempDirectory("r09").toFile(),"summaries.json")
   val store=SessionSummaries(file)
   val ka=DeepMemory.key(a.messages);val kb=DeepMemory.key(b.messages)
   store.put(ka,12,"SYNTHETIC-A private summary")
   val restored=SessionSummaries(file)
   val shown=MemorySearch.summaryItems(restored.toJson(),listOf(b))
   println("A/B summary keys equal=${ka==kb} direct B summary=${restored.get(kb)?.text} filtered B items=${shown.map{it.text}}")
   assertTrue("Other project's summary may not appear in B",restored.get(kb)==null &&
       shown.none{it.text.contains("SYNTHETIC-A")})
 }
 @Test fun archiveCannotCiteStaleContentAtSameMessageIdentity(){
   val old=ChatSession("C","title",listOf(ChatMessage("user","quasar archived synthetic text",100),ChatMessage(
       "assistant","old nebula answer",101)),101)
   val fresh=old.copy(messages=listOf(ChatMessage("user","replacement content",100),ChatMessage(
       "assistant","replacement answer",102)),updatedAt=102)
   val filler=(1..40).map{chat("f$it","","filler$it",1000L+it*50)}
   val index=FakeArchive()
   val first=ArchiveSearch.past(listOf(old)+filler,"quasar nebula", emptySet(),index)!!
   assertTrue(first.any{it.contains("quasar archived")})
   val after=ArchiveSearch.past(listOf(fresh)+filler,"quasar nebula",emptySet(),index)!!
   println("same ref after changed bytes, stale result=$after")
   assertFalse("Index row must be validated against actual current content, not ref presence " +
       "only",after.any{it.contains("quasar archived")||it.contains("old nebula")})
 }
 @Test fun controlDifferentTimesAndExplicitArchiveRemoval(){
   val a=chat("A","Private","SYNTHETIC-A",100);val b=chat("B","Other","SYNTHETIC-B",1000)
   assertEquals(b.messages,DeepMemory.conversationOf(listOf(a,b),b.messages.takeLast(10)))
   val index=FakeArchive()
   ArchiveSearch.sync(listOf(a,b),index)
   index.remove(a.id)
   assertTrue(index.rows.keys.none{it.startsWith("chat:A:")})
 }
}
