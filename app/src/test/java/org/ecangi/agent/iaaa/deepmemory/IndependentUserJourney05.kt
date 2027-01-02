package org.ecangi.agent.iaaa.deepmemory
import org.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
class IndependentUserJourney05 {
 private fun store()=FactStore(File(Files.createTempDirectory("audit05").toFile(),"facts.json"))
 private fun row(id:String,text:String="synthetic same fact")=JSONObject().put("id",id).put("text",text).put(
     "kind","FACT").put("status","CONFIRMED").put("source","owner").put("project","P").put("created",1).put(
     "updated",10)
 private fun actual(s:FactStore)=MemoryRestoreVerification.Actual(s,JSONObject(),emptyList(),emptyList(),null,null)
 private fun input(f:JSONArray)=MemoryRestoreInput(f,JSONObject(),emptyList(),JSONArray())
 @Test fun lawfulWithinBackupDedupCannotBeFlaggedAsMissingData(){
  val s=store();val before=MemoryRestoreVerification.Baseline.capture(actual(s))
  val bundle=JSONArray().put(row("a")).put(row("b"))
  val changed=s.mergeFrom(bundle);val result=MemoryRestoreVerification.verify(input(bundle),actual(s),before)
  println("lawful same-scope duplicates changed=$changed stored=${s.all().map{it.id}} missing=${result.missing}")
  assertEquals(1,s.all().size)
  assertTrue("A lawful same-scope duplicate is retained, not missing",result.missing.isEmpty())
 }
 @Test fun distinctNewFactMissingStillFails(){
  val s=store();val before=MemoryRestoreVerification.Baseline.capture(actual(s))
  s.mergeFrom(JSONArray().put(row("a")))
  val expected=JSONArray().put(row("a")).put(row("b","synthetic distinct fact"))
  assertTrue(MemoryRestoreVerification.verify(input(expected),actual(s),before).missing.isNotEmpty())
 }
}
