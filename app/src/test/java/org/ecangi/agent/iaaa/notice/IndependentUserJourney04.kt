package org.ecangi.agent.iaaa.notice
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.io.File
class IndependentUserJourney04 {
 private fun row(i:Int,state:NoticeState=NoticeState.POSTED)=NoticeLedger.Row(
     "a$i",NoticeKind.TASKS,i,"mark$i",state,i.toLong(),
     title=if(state==NoticeState.POSTED)"t" else "",body=if(state==NoticeState.POSTED)"b" else "",token="$i")
 @Test fun activeUnseenNotificationEvictionCannotBeReportedAsComplete(){
  val key=javax.crypto.spec.SecretKeySpec(ByteArray(32){41},"AES")
  DeviceKey.override={key}
  try{
    val file=File(Files.createTempDirectory("audit04").toFile(),"notices.json"); val l=NoticeLedger(file)
    for(i in 1..120) assertTrue(l.put(row(i)))
    val reported=l.put(row(121))
    val remains=l.row("a1")!=null
    println("old still waiting=${remains} latest reported complete=$reported rows=${l.all().size}")
    assertTrue("A waiting notification cannot be silently evicted",remains||!reported)
    if (!remains) assertFalse("The gap remains after reopen",NoticeLedger(file).settle())
  }finally{DeviceKey.override=null}
 }
 @Test fun closedHistoryEvictionCanStayBoundedWithoutLosingAWaitingNotice(){
  val key=javax.crypto.spec.SecretKeySpec(ByteArray(32){41},"AES")
  DeviceKey.override={key}
  try {
   val l=NoticeLedger(File(Files.createTempDirectory("audit04-control").toFile(),"notices.json"))
   assertTrue(l.put(row(1,NoticeState.DISMISSED)))
   for(i in 2..121) assertTrue(l.put(row(i)))
   assertEquals(120,l.all().size)
   assertNull(l.row("a1"))
  }finally{DeviceKey.override=null}
 }
}
