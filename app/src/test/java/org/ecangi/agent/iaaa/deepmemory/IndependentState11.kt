package org.ecangi.agent.iaaa.deepmemory
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.ChatBranch
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

class IndependentState11 {
 private val m=ChatMessage("assistant","synthetic answer",2,verification="verified-synthetic",rawReply="raw-synthetic",attachment="local-file",outputs=listOf("report"),moreAttachments=listOf("second"))
 private val c=ChatSession("chat","synthetic",listOf(ChatMessage("user","question",1),m),3,branches=listOf(
     ChatBranch(1,listOf(ChatMessage("user","original wording",6)))))
 private fun proof(actual:ChatSession):ConversationRestoreProof.Counts {
  val b=JSONObject();ConversationRestoreProof.capture(b,listOf(c))
  return ConversationRestoreProof.check(emptyList(),listOf(actual),b)
 }
 @Test fun oldLocalAttachmentAndEvidenceCannotDisappearUnnoticed(){
  val variants=listOf(m.copy(attachment=null),m.copy(moreAttachments=emptyList()),m.copy(verification=null),m.copy(
      rawReply=null),m.copy(outputs=emptyList()))
  for(v in variants){val p=proof(c.copy(messages=listOf(c.messages[0],v)));println(
      "metadata altered: missing=${p.messagesMissing} sessions=${p.sessionsMissing}");assertTrue(
      p.messagesMissing+p.sessionsMissing>0)}
 }
 @Test fun oldVersionCannotBeMovedToWrongAnchorAndStillBeProved(){
  val p=proof(c.copy(branches=listOf(c.branches[0].copy(after=999))))
  println("branch anchor changed: missing=${p.messagesMissing} sessions=${p.sessionsMissing}")
  assertTrue(p.messagesMissing+p.sessionsMissing>0)
 }
 @Test fun intactOriginalPasses(){val p=proof(c);assertEquals(0,p.messagesMissing+p.sessionsMissing)}
}
