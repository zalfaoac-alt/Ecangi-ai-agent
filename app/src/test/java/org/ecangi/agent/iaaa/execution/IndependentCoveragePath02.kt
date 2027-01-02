package org.ecangi.agent.iaaa.execution
import org.junit.Test
import org.junit.Assert.assertEquals
class IndependentCoveragePath02 {
 private val at=10_000L
 private fun task(id:String,state:TaskMachine.State)=ExecutionStore.Task(
     id,"synthetic goal","owner",state,listOf(ExecutionStore.Step("s","Local step","remember","{}","")))
 @Test fun networkResourceCannotSuppressAnEquallyDueLocalDeadline(){
  val a=task("a",TaskMachine.State.WAITING_FOR_RESOURCE)
  val b=task("b",TaskMachine.State.WAITING_FOR_APPROVAL).copy(deadline=at+ExecutionTasks.RESOURCE_WAIT)
  val wake=ExecutionTasks.nextWake(listOf(a,b),at)
  println("tie resource/deadline wake=$wake")
  assertEquals(ExecutionTasks.Wake(ExecutionTasks.RESOURCE_WAIT,false),wake)
 }
 @Test fun onlyNetworkResourceCanWaitForNetwork(){
  val a=task("a",TaskMachine.State.WAITING_FOR_RESOURCE)
  assertEquals(ExecutionTasks.Wake(ExecutionTasks.RESOURCE_WAIT,true),ExecutionTasks.nextWake(listOf(a),at))
 }
}
