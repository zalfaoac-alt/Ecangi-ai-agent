package org.ecangi.agent.iaaa.notice
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.io.File
class IndependentNoticeRound14 {
 private val key=javax.crypto.spec.SecretKeySpec(ByteArray(32){36},"AES")
 private fun ledger():Pair<File,NoticeLedger>{val f=File(Files.createTempDirectory("r14")
     .toFile(),"notice.json");return f to NoticeLedger(f)}
 private fun row(n:Notice,at:Long=10,token:String=n.key)=NoticeLedger.Row(
     n.key,n.kind,n.id,NoticeRules.mark(n.title,n.body,n.occasion),
     NoticeState.POSTED,at,title=n.title,body=n.body,token=token)
 @Test fun differentNoticeKeysWithSameIdCannotMasqueradeAsAlreadyVisible(){
    val a=Notice(NoticeKind.TASKS,"task:Aa","A","First synthetic")
    val b=Notice(NoticeKind.TASKS,"task:BB","B","Second synthetic")
    assertNotEquals(a.key,b.key);assertEquals(a.id,b.id)
    val rows=listOf(row(a),row(b))
    // Same integer collision, actual tagged identity must keep the two postings separate.
    val ai=NoticeIdentity.of(a.key,a.id); val bi=NoticeIdentity.of(b.key,b.id)
    assertNotEquals(ai,bi)
    val fakeShowing=linkedMapOf(ai to a.key,bi to b.key)
    assertEquals(2,fakeShowing.size)
    fakeShowing.remove(ai)
    val lost=NoticeRules.lost(rows,fakeShowing.keys,11)
    val repeated=NoticeRules.repeated(a.kind,rows[0].mark,rows[0],ai in fakeShowing.keys,11)
    val waiting=NoticeRedress.waiting(rows,fakeShowing.keys)
    println("same id=${a.id} visible=${fakeShowing.values} lost=${lost.map{it.key}} A treated repeated=$repeated privacy waiting=$waiting")
    assertTrue("Absent A must not be suppressed by visible B",lost.any{it.key==a.key} && !repeated)
    assertEquals(setOf(b.key),waiting)
 }
 @Test fun overflowOfFailedWritesMustNotSilentlyDiscardDismissalOfAnotherNotice(){
    val (file,l)=ledger()
    val a=Notice(NoticeKind.TASKS,"A","A","first synthetic")
    val b=Notice(NoticeKind.TASKS,"B","B","second synthetic")
    DeviceKey.override={key}
    try{
       assertTrue(l.put(row(a)))
       DeviceKey.override={null}
       assertFalse(l.close(a.key,NoticeState.DISMISSED,token=a.key,now=11))
       // Same other key many times, not 121 distinct notices. This must not evict A from the bounded row store.
       for(i in 1..121) assertFalse(l.put(row(b,at=20L+i,token="b$i")))
       DeviceKey.override={key}
       val settled=l.settle();val reopened=NoticeLedger(file)
       val gap=NoticeGap.next(5,settled,here=true,now=200)
       println("settled=$settled persisted " +
           "A=${reopened.row(a.key)?.state} totalRows=${reopened.all().size} gapAfter=$gap")
       assertTrue("Lost dismissal must remain recorded, or recovery must report gap",reopened.row(a.key)
           ?.state==NoticeState.DISMISSED || gap!=0L)
    }finally{DeviceKey.override=null}
 }
 @Test fun clockRollbackCannotClearIrrecoverableRecordGap(){
    val saved=100_000L;val next=NoticeGap.next(saved,recorded=true,here=false,now=saved-1)
    println("old gap before rollback=$saved after=$next")
    assertEquals("Negative elapsed wall time cannot prove seven days passed",saved,next)
 }
 @Test fun controlDistinctIdsAndNormalDurableDismissal(){
    val a=Notice(NoticeKind.TASKS,"A","a","body");val b=Notice(NoticeKind.TASKS,"B","b","body")
    val rows=listOf(row(a),row(b));assertNotEquals(a.id,b.id)
    assertEquals(listOf(a.key),NoticeRules.lost(rows,setOf(NoticeIdentity.of(b.key,b.id)),11).map{it.key})
    val (f,l)=ledger();DeviceKey.override={key};try{
      assertTrue(l.put(row(a)));assertTrue(l.close(a.key,NoticeState.DISMISSED,token=a.key))
      assertEquals(NoticeState.DISMISSED,NoticeLedger(f).row(a.key)?.state)
    }finally{DeviceKey.override=null}
 }

 @Test fun dissimilarOverflowCannotCertifyACompleteLedger(){
    val (_,ledger)=ledger()
    val a=Notice(NoticeKind.TASKS,"a","a","synthetic")
    DeviceKey.override={key}
    try {
      assertTrue(ledger.put(row(a)))
      DeviceKey.override={null}
      assertFalse(ledger.close(a.key,NoticeState.DISMISSED,token=a.key,now=11))
      for (i in 1..121) assertFalse(ledger.put(row(Notice(NoticeKind.TASKS,"queued-$i","x","synthetic"))))
      DeviceKey.override={key}
      assertFalse("bounded overflow is explicitly not complete",ledger.settle())
      assertFalse(ledger.settle())
      assertEquals(5L,NoticeGap.next(5,recorded=false,here=true,now=200))
    } finally { DeviceKey.override=null }
 }
}
