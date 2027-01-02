package org.ecangi.agent.iaaa.deepmemory
import org.json.*
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.io.File
import java.nio.file.Files
class IndependentCompositeRound20 {
 private fun store()=FactStore(File(Files.createTempDirectory("r20").toFile(),"facts.json"))
 private enum class FixtureState(val status: String, val trashed: Boolean) {
     CONFIRMED("CONFIRMED", false), PROVISIONAL("PROVISIONAL", false), TRASHED("CONFIRMED", true)
 }
 private fun row(id:String,txt:String,project:String,at:Long, state: FixtureState = FixtureState.CONFIRMED)=
  JSONObject().put("id",id).put("text",txt).put("kind","FACT").put("project",project).put("status",state.status).put(
      "source",if(state.status=="CONFIRMED")"owner" else "model").put("created",1).put("updated",at).put(
      "trashed",state.trashed)
 private fun actual(s:FactStore)=MemoryRestoreVerification.Actual(s,JSONObject(),emptyList(),emptyList(),null,null)
 private fun arr(r:JSONObject)=JSONArray().put(r)
 private fun input(r:JSONObject)=MemoryRestoreInput(arr(r),JSONObject(),emptyList(),JSONArray())
 @Test fun realMergeIncorrectScopeSuppressionCannotReceiveCleanRestoreVerdict(){
  val s=store();val text="synthetic project frozen delivery"
  s.mergeFrom(arr(row("A",text,"Alpha",10,state=FixtureState.TRASHED)))
  val before=MemoryRestoreVerification.Baseline.capture(actual(s))
  val incoming=row("B",text,"Beta",20)
  val changed=s.mergeFrom(arr(incoming))
  val result=MemoryRestoreVerification.verify(input(incoming),actual(s),before)
  val live=s.all().any{it.project=="Beta"&&it.text==text}
  println("actual merge changed=$changed liveBeta=$live restore " +
      "missing=${result.missing} preserved=${result.preserved}")
  assertTrue("Incoming project must survive a different project tombstone",live)
  assertTrue("Correct combined restore must be clean",result.missing.isEmpty())
 }
 @Test fun correctAuthorityPreservingMergeMustBeRecognizedByVerifier(){
  val s=store();s.mergeFrom(arr(row("shared","synthetic verified owner value","P",10)))
  val before=MemoryRestoreVerification.Baseline.capture(actual(s))
  val next=row("shared","synthetic proposed model value","P",20, FixtureState.PROVISIONAL)
  s.mergeFrom(arr(next))
  val result=MemoryRestoreVerification.verify(input(next),actual(s),before)
  assertEquals("synthetic verified owner value",s.get("shared")!!.text)
  assertTrue(s.all().any{it.status==FactStore.Status.CONTRADICTED&&it.text==next.getString("text")})
  println("owner value retained, proposed value staged as CONTRADICTED; verifier missing=${result.missing}")
  assertTrue("Valid authority-preserving restore must not be rejected as missing",result.missing.isEmpty())
 }
 @Test fun actualStrengtheningFromOwnerMustNotBeReportedAsUnchanged(){
  val s=store();val text="synthetic provisional reference"
  s.mergeFrom(arr(row("old",text,"P",10, FixtureState.PROVISIONAL)))
  val before=MemoryRestoreVerification.Baseline.capture(actual(s))
  val next=row("new",text,"P",20)
  val changed=s.mergeFrom(arr(next));assertEquals(1,changed)
  assertEquals(FactStore.Status.CONFIRMED,s.get("old")!!.status)
  val result=MemoryRestoreVerification.verify(input(next),actual(s),before)
  println("actual strengthened count=$changed report " +
      "restored=${result.restored} preserved=${result.preserved} missing=${result.missing}")
  assertTrue("Proof should record stronger authority, not claim preserved only",result.restored>0 &&
      result.missing.isEmpty())
 }
 @Test fun controlNewDistinctFactIsMergedAndVerified(){
  val s=store();s.mergeFrom(arr(row("A","synthetic first word","Alpha",10)))
  val before=MemoryRestoreVerification.Baseline.capture(actual(s))
  val next=row("B","synthetic unrelated second word","Beta",20)
  assertEquals(1,s.mergeFrom(arr(next)))
  val result=MemoryRestoreVerification.verify(input(next),actual(s),before)
  assertTrue(result.missing.isEmpty());assertEquals(1,result.restored)
 }
}
