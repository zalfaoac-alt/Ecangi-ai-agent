package org.ecangi.agent.iaaa.deepmemory
import org.ecangi.agent.cleanv2.components.ChatMessage
import java.io.File
import java.nio.file.Files
import javax.crypto.spec.SecretKeySpec
import org.junit.*
import org.junit.Assert.assertEquals
class IndependentState14 {
 private lateinit var store:SessionSummaries
 @Before fun setup(){DeviceKey.override={SecretKeySpec(ByteArray(32){9},"AES")};store=SessionSummaries(
     File(Files.createTempDirectory("summary-order").toFile(),"summaries.json"))}
 @After fun reset(){DeviceKey.override=null}
 @Test fun lateCompletionMustNotRegressAValidNewerSummary(){
  val conversation=(1..12).map{ChatMessage("user","synthetic ${it}",it.toLong())}
  val key=ConversationIdentity.windowKey(conversation)
  store.put(key,8,"newer result",ConversationIdentity.fingerprint(conversation,8))
  store.put(key,4,"late older result",ConversationIdentity.fingerprint(conversation,4))
  val result=store.getVerified(key,conversation)
  println("after late completion covered=${result?.covered} text=${result?.text}")
  assertEquals(8,result?.covered);assertEquals("newer result",result?.text)
 }
 @Test fun laterNewerSummaryUpdatesControl(){
  val convo=(1..12).map{ChatMessage("user","synthetic ${it}",it.toLong())};val key=ConversationIdentity.windowKey(convo)
  store.put(key,4,"older",ConversationIdentity.fingerprint(convo,4));store.put(
      key,8,"newer",ConversationIdentity.fingerprint(convo,8))
  assertEquals(8,store.getVerified(key,convo)?.covered)
 }
}
