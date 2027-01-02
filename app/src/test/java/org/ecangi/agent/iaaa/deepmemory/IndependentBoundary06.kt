package org.ecangi.agent.iaaa.deepmemory
import org.json.*
import org.junit.Test
import org.junit.Assert.assertTrue
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import java.io.File
import java.nio.file.Files
class IndependentBoundary06 {
 private fun store()=FactStore(File(Files.createTempDirectory("audit06").toFile(),"facts.json"))
 private fun row(project:String)=JSONObject().put("id","scope-local").put("text","synthetic project-only fact").put(
     "kind","FACT").put("project",project).put("status","CONFIRMED").put("updated",20).put("created",10)
 private fun actual(s:FactStore)=MemoryRestoreVerification.Actual(s,JSONObject(),emptyList(),emptyList(),null,null)
 private fun empty()=MemoryRestoreInput(JSONArray(),JSONObject(),emptyList(),JSONArray())
 @Test fun legacyOrDamagedBaselineCannotAuthorizeLostProjectScope(){
  val old=store();old.mergeFrom(JSONArray().put(row("PrivateProject")))
  val valid=MemoryRestoreVerification.Baseline.capture(actual(old))
  val stripped=JSONObject(valid.encode()).apply { remove("factScope");remove("factIdentity");remove("factState");remove(
      "factWords") }
  val corrupt=store();corrupt.mergeFrom(JSONArray().put(row("")))
  val answer=MemoryRestoreVerification.verify(empty(),actual(corrupt),MemoryRestoreVerification.Baseline(stripped))
  println("scope evidence removed, final global, missing=${answer.missing}")
  assertTrue("An incomplete baseline must not verify a private fact whose project is now " +
      "global",answer.missing.isNotEmpty())
 }
 @Test fun completeBaselineDetectsScopeLossAndIntactControl(){
  val old=store();old.mergeFrom(JSONArray().put(row("PrivateProject")))
  val valid=MemoryRestoreVerification.Baseline.capture(actual(old))
  assertTrue(MemoryRestoreVerification.verify(empty(),actual(old),valid).missing.isEmpty())
  val corrupt=store();corrupt.mergeFrom(JSONArray().put(row("")))
  assertTrue(MemoryRestoreVerification.verify(empty(),actual(corrupt),valid).missing.isNotEmpty())
 }

 @Test fun legacyConversationWithoutMetadataCannotProvePrivateTrashState(){
  val old=store()
  val original=ChatSession("chat","synthetic",listOf(
      ChatMessage("user","text",1)),2,trashed=true,trashRevision=4,project="PrivateProject")
  fun withChat(c:ChatSession)=MemoryRestoreVerification.Actual(old,JSONObject(),listOf(c),emptyList(),null,null)
  val v=MemoryRestoreVerification.Baseline.capture(withChat(original))
  val stripped=MemoryRestoreVerification.Baseline(JSONObject(v.encode()).apply{remove("sessionMeta")})
  val damaged=original.copy(trashed=false,trashRevision=0,project="")
  val result=MemoryRestoreVerification.verify(empty(),withChat(damaged),stripped)
  println("legacy chat missing meta, final global and live, missing=${result.missing}")
  assertTrue(result.missing.any{it.startsWith("conversations")})
 }
}
