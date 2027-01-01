package org.ecangi.agent.iaaa.execution
import org.junit.Test
import org.junit.Assert.assertTrue
class IndependentModelMatrix06 {
 @Test fun exhaustiveTransitionMatrixHonorsTerminalAndUncertainEffectInvariants(){
  val errors=mutableListOf<String>();var checked=0
  for(s in TaskMachine.State.entries)for(e in TaskMachine.Event.entries){
   checkPair(s, e, errors)
   checked++
  }
  assertTrue(checked == TaskMachine.State.entries.size * TaskMachine.Event.entries.size)
  println("state/event pairs=$checked violations=$errors")
  assertTrue(errors.toString(),errors.isEmpty())
 }
 private fun checkPair(s: TaskMachine.State, e: TaskMachine.Event, errors: MutableList<String>) {
  val n=TaskMachine.next(s,e)
  if(s.terminal && n!=null)errors+="terminal $s + $e -> $n"
  if(s==TaskMachine.State.WAITING_FOR_APPROVAL && n==TaskMachine.State.RUNNING)errors+="approval skipped"
  if(s==TaskMachine.State.OUTCOME_UNKNOWN) {
   val allowed = uncertainNext(e)
   if(n!=allowed)errors+="unresolved effect $e expected=$allowed actual=$n"
  }
 }
 private fun uncertainNext(e: TaskMachine.Event) = when(e) {
  TaskMachine.Event.OWNER_RETRY,TaskMachine.Event.OWNER_CONFIRMED_DONE->TaskMachine.State.QUEUED
  TaskMachine.Event.UNCERTAIN,TaskMachine.Event.CANCEL->TaskMachine.State.OUTCOME_UNKNOWN
  else->null
 }
}
