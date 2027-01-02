package org.ecangi.agent.iaaa.deepmemory
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.projects.ProjectStore
import org.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.io.File
class IndependentRestoreRound05 {
 private fun store()=FactStore(File(Files.createTempDirectory("r05").toFile(),"facts.json"))
 private fun fact(id:String,project:String="Work", text:String="synthetic private project detail")=
     JSONObject().put("id",id).put("text",text).put("kind","FACT").put("status","CONFIRMED").put("project",project).put(
         "updated",10).put("created",1)
 private fun actual(f:FactStore=store(),s:List<ChatSession> = emptyList(),p:List<ProjectStore.Project> =
     emptyList(),notes:SovereignMemory.Snapshot?=null)=
     MemoryRestoreVerification.Actual(f,JSONObject(),s,p,notes,null)
 private fun input(f:JSONArray=JSONArray(),s:List<ChatSession> =
     emptyList(),p:JSONArray=JSONArray())=MemoryRestoreInput(f,JSONObject(),s,p)
 @Test fun verifierMustDetectLocalOnlyFactAndConversationLostDuringRestore() {
     val old=store();old.mergeFrom(JSONArray().put(fact("local")))
     val local=ChatSession("localChat","local only",listOf(ChatMessage("user","local conversation",2)),2,project="Work")
     val baseline=MemoryRestoreVerification.Baseline.capture(actual(old,listOf(local)))
     val incoming=fact("remote","Other","new synthetic fact")
     val final=store();final.mergeFrom(JSONArray().put(incoming))
     val result=MemoryRestoreVerification.verify(input(f=JSONArray().put(incoming)),actual(final),baseline)
     println("baseline local-only fact and chat absent after synthetic fault, " +
         "missing=${result.missing} restored=${result.restored}")
     assertTrue("Local-only fact is missing",result.missing.any { it.startsWith("facts (") })
     assertTrue("Local-only chat is missing",result.missing.any { it.startsWith("conversations (") })
 }
 @Test fun verifierMustDetectPrivateProjectFactMadeGlobal() {
     val baseline=MemoryRestoreVerification.Baseline.capture(actual())
     val expected=fact("private")
     val broken=JSONObject(expected.toString()).put("project","")
     val final=store();final.mergeFrom(JSONArray().put(broken))
     assertEquals("",final.all().single().project)
     val result=MemoryRestoreVerification.verify(input(f=JSONArray().put(expected)),actual(final),baseline)
     println("project expected=Work actual=global missing=${result.missing}")
     assertTrue("Changing fact project scope is a privacy violation even if text unchanged",result.missing.isNotEmpty())
 }
 @Test fun verifierMustDetectConversationPrivacyAndTrashMetadataCorruption() {
     val baseline=MemoryRestoreVerification.Baseline.capture(actual())
     val expected=ChatSession("S","same title",listOf(
         ChatMessage("user","same content",1)),2,trashed=true,trashRevision=3,project="Work")
     val corrupted=expected.copy(trashed=false,trashRevision=0,project="")
     val result=MemoryRestoreVerification.verify(input(s=listOf(expected)),actual(s=listOf(corrupted)),baseline)
     println("chat content unchanged, privacy/trash metadata lost, missing=${result.missing}")
     assertTrue("Trash and project isolation are part of recovered data",result.missing.isNotEmpty())
 }
 @Test fun verifierMustDetectMissingMessageMultiplicity() {
     val baseline=MemoryRestoreVerification.Baseline.capture(actual())
     val msg=ChatMessage("user","same synthetic message",1)
     val expected=ChatSession("S","title",listOf(msg,msg),2)
     val corrupted=expected.copy(messages=listOf(msg))
     val result=MemoryRestoreVerification.verify(input(s=listOf(expected)),actual(s=listOf(corrupted)),baseline)
     println("messages expected=2 actual=1 missing=${result.missing} restored=${result.restored}")
     assertTrue("One record cannot satisfy two required message occurrences",result.missing.isNotEmpty())
 }
 @Test fun controlMissingIncomingAndIntactRestore() {
     val expected=fact("known");val baseline=MemoryRestoreVerification.Baseline.capture(actual())
     val absent=MemoryRestoreVerification.verify(input(f=JSONArray().put(expected)),actual(),baseline)
     assertTrue(absent.missing.isNotEmpty())
     val correct=store();correct.mergeFrom(JSONArray().put(expected))
     assertTrue(MemoryRestoreVerification.verify(input(f=JSONArray().put(expected)),actual(correct),baseline)
         .missing.isEmpty())
 }
}
