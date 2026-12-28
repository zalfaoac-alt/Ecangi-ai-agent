package org.ecangi.agent.iaaa.deepmemory
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
class IndependentDifferential19 {
 @Test fun distinctTitleAndProjectTuplesCannotHaveIdenticalRestoreProof(){
  val incoming=ChatSession("synthetic","red\u0001blue",listOf(ChatMessage("user","fixture",1)),2,project="green")
  val mutated=incoming.copy(title="red",project="blue\u0001green")
  assertNotEquals(incoming.title,mutated.title);assertNotEquals(incoming.project,mutated.project)
  val good=ConversationRestoreProof.check(listOf(incoming),listOf(incoming),JSONObject())
  val bad=ConversationRestoreProof.check(listOf(incoming),listOf(mutated),JSONObject())
  println("correct=${good.sessionsMissing}; changed tuple=${bad.sessionsMissing}")
  assertEquals(0,good.sessionsMissing);assertTrue(bad.sessionsMissing>0)
 }
}
