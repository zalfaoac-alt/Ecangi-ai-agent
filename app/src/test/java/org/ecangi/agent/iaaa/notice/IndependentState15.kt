package org.ecangi.agent.iaaa.notice
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONArray
import java.io.File
import java.nio.file.Files
import javax.crypto.spec.SecretKeySpec
import org.junit.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
class IndependentState15 {
 private lateinit var file:File
 @Before fun setup(){DeviceKey.override={SecretKeySpec(ByteArray(32){11},"AES")};file=File(
     Files.createTempDirectory("notice-order").toFile(),"notice.json")}
 @After fun reset(){DeviceKey.override=null}
 private fun row(key:String,token:String)=NoticeLedger.Row(
     key,NoticeKind.TASKS,7,"mark",NoticeState.POSTED,10,title="test",body="synthetic",token=token)
 @Test fun contradictoryDuplicateLedgerRowsCannotBeCertifiedComplete(){
  SecureJson.write(file,JSONArray().put(NoticeLedger.encode(row("same","old"))).put(
      NoticeLedger.encode(row("same","new"))).toString())
  val ledger=NoticeLedger(file)
  val settled=ledger.settle()
  println("duplicate rows settled=$settled, count=${runCatching{ledger.all().size}.getOrNull()}")
  assertFalse("A contradictory duplicate history must not certify completeness",settled)
 }
 @Test fun validLedgerStillCertifiesComplete(){
  val ledger=NoticeLedger(file);assertTrue(ledger.put(row("one","old")));assertTrue(ledger.settle());assertEquals(
      1,ledger.all().size)
 }
}
