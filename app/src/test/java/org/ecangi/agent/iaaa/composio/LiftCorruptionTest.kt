package org.ecangi.agent.iaaa.composio
import org.junit.Test
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
class LiftCorruptionTest {
 @After fun reset() { AccountRules.use(object : AccountRules.Persistence {
  override fun read(): String? = null; override fun write(text: String) = Unit }) }
 private class Saved(val first:String?, val second:String?):AccountRules.Persistence {
  override fun read()=first
  override fun spare()=second
  override fun write(text:String)=Unit
 }
 private fun oldLift()=AccountRulesText.encode(mapOf(
  "ca_composio" to AccountRules.Rule("gmail","same mailbox",kind=AccountRules.Kind.WORK,excluded=true),
  "ca_direct_old" to AccountRules.Rule("gmail","same mailbox",lifted=true)))
 private fun checkFailClosed(first:String?,second:String?){
  AccountRules.use(Saved(first,second))
  val offered=AccountRules.visible("gmail",listOf(ComposioClient.Account("ca_direct_old","same mailbox")))
  assertTrue("unconfirmed lift survived damaged/missing mirror",offered.isEmpty())
 }
 @Test fun oneDamagedMirrorCannotConfirmLift(){checkFailClosed(oldLift(),"{broken")}
 @Test fun oneMissingMirrorCannotConfirmLift(){checkFailClosed(null,oldLift())}
 @Test fun bothReadableMirrorsMustContainLiftMarker(){
  val missing=AccountRulesText.encode(mapOf("ca_composio" to AccountRules.Rule("gmail","same mailbox",
   kind=AccountRules.Kind.WORK,excluded=true)))
  checkFailClosed(oldLift(),missing)
 }
 @Test fun identicalLiftMirrorsPreserveOwnerChoice(){
  val text=oldLift();AccountRules.use(Saved(text,text))
  assertEquals(1,AccountRules.visible("gmail",
   listOf(ComposioClient.Account("ca_direct_old","same mailbox"))).size)
 }
}
