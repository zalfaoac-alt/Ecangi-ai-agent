package org.ecangi.agent.iaaa
import org.junit.Test
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
class IndependentRepresentation11 {
 @Test fun ambiguousOrNonstandardNativeReceiptsNeverAcquireAuthority(){
  val call=NativeToolCall("fixture","save_to_file","{}")
  val bad=listOf("""{"saved":false,"saved":true}""","""{"ok":false,"ok":true}""",
   """{"saved":false,"s\u0061ved":true}""","""{'saved':true}""","""{saved:true}""","""{"saved":true,}""","""{"saved":true/*comment*/}""")
  val accepted=bad.filter{ReturnedToolResult.record(call,it).success}
  println("JSON runtime="+org.json.JSONObject::class.java.protectionDomain?.codeSource?.location?.path+" malformed " +
      "accepted=$accepted")
  assertTrue(accepted.toString(),accepted.isEmpty())
 }
 @Test fun validAndExplicitRefusalRetainMeaning(){
  val call=NativeToolCall("fixture","save_to_file","{}")
  assertTrue(ReturnedToolResult.record(call,"""{"saved":true}""").success)
  assertFalse(ReturnedToolResult.record(call,"""{"saved":false}""").success)
 }
}
