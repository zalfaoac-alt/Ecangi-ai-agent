package org.ecangi.agent.iaaa.composio
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.json.JSONObject
class IndependentState13 {
 @Test fun corruptedDirectToolkitMustNotRemoveProtectiveLimitsOnOtherGmailRoute(){
  val id=DirectGmailAccount.idForLabel("synthetic@example.invalid")!!
  val row=JSONObject().put("l","synthetic@example.invalid").put("k","WORK").put("x",true)
  val rules=AccountRulesText.parse(JSONObject().put(id,row).toString())!!
  val newRoute=AccountRulesText.firstMet("synthetic-composio","gmail",rules,AccountRules.Rule())
  println("missing direct toolkit, second route excluded=${newRoute.excluded}, kind=${newRoute.kind}")
  assertTrue(newRoute.excluded);assertEquals(AccountRules.Kind.WORK,newRoute.kind)
 }
 @Test fun knownDirectToolkitControl(){
  val id=DirectGmailAccount.idForLabel("synthetic@example.invalid")!!
  val row=JSONObject().put("t","gmail").put("l","synthetic@example.invalid").put("k","WORK").put("x",true)
  val rules=AccountRulesText.parse(JSONObject().put(id,row).toString())!!
  assertTrue(AccountRulesText.firstMet("synthetic-composio","gmail",rules,AccountRules.Rule()).excluded)
 }
}
