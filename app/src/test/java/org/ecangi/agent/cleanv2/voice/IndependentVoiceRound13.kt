package org.ecangi.agent.cleanv2.voice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
class IndependentVoiceRound13 {
 private class Recorder:Speaker {
    val said=mutableListOf<String>();var stops=0
    override fun say(text:String,utterance:String,flush:Boolean):Boolean{said+=utterance;return true}
    override fun silence(){stops++}
 }
 @Test fun delayedDuplicateStartMustNotRewindActiveSpeech(){
    val s=Recorder();val shown=mutableListOf<ReadingNow?>()
    val r=Reading("r","m",listOf("first","second","third"),s,{shown+=it},{})
    r.start();r.started("r#0#0");r.ended("r#0#0",true);r.started("r#0#1")
    assertEquals("second",shown.last()?.text)
    r.started("r#0#0")
    println("duplicate prior sentence callback now=${shown.last()?.text} queue=${s.said}")
    assertEquals("Late event must not rewind the current sentence","second",shown.last()?.text)
 }
 @Test fun endWithoutStartCannotLeaveQueueAndUiStalled(){
    val s=Recorder();val shown=mutableListOf<ReadingNow?>();var fails=0
    val r=Reading("r","m",listOf("first","second"),s,{shown+=it},{fails++})
    r.start();r.ended("r#0#0",true)
    println("terminal first event without start, enqueued=${s.said}, failure=$fails, visible=${shown.lastOrNull()}")
    assertTrue("Successful end must queue next sentence or explicitly terminate", "r#0#1" in s.said || fails>0 ||
        s.stops>0)
 }
 @Test fun invalidRangeCannotCrashAReadingSpeedChange(){
    val s=Recorder();var fails=0
    val r=Reading("r","m",listOf("one two","three"),s,{}, {fails++})
    r.start();r.started("r#0#0");r.range("r#0#0",-3,2)
    val reaction=runCatching{r.again()}
    println("negative range then speed change " +
        "exception=${reaction.exceptionOrNull()?.javaClass?.simpleName}, reportedFailure=$fails")
    assertTrue("Invalid platform event may not throw from UI rate change",reaction.isSuccess)
 }
 @Test fun enginePreparationFailureMustNotLeaveBrokenEngineMarkedReady(){
    val events=mutableListOf<()->Unit>();var shut=0;var prepare=0;var delivered:String?=null
    val engine=OneEngine<String>({_,work->events+=work},{prepare++;error("synthetic prepare failure")},{shut++})
    engine.with({tell->tell(true);"first"}){delivered=it}
    val prepared=runCatching{events.removeAt(0).invoke()}
    var nextCreate=0
    engine.with({tell->nextCreate++;tell(true);"next"}){delivered=it}
    println("prepare exception=${prepared.exceptionOrNull()?.javaClass?.simpleName}, prepare=$prepare shutdown=$shut nextCreate=$nextCreate delivered=$delivered")
    assertTrue("Preparation error must be contained and broken engine not reused",prepared.isSuccess && shut>=1 &&
        delivered!="first")
 }
 @Test fun controlStopIgnoresLatePriorPass(){
    val s=Recorder();val shown=mutableListOf<ReadingNow?>()
    val r=Reading("r","m",listOf("first","second"),s,{shown+=it},{})
    r.start();r.started("r#0#0");r.again();val n=s.said.size;r.started("r#0#1");assertEquals(n,s.said.size)
    r.stop();r.started("r#1#0");assertNull(shown.last())
 }
}
