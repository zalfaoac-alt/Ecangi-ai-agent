package org.ecangi.agent.iaaa.schedule
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.cleanv2.ChatTurn
import org.ecangi.agent.iaaa.MemoryProvider
import android.content.Context
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.Assert.*
class ScheduleInFlightRevocationTest{
 @Test fun disablingScheduleAfterPermitBeforeModelDispatchCannotSendRequest()=runBlocking<Unit>{
  val c=Context();val r=ModuleRegistry.forApp(c)
  assertTrue(r.setEnabled(ScheduleModule.ID,true,confirmed=true))
  val entry=ScheduledWorker.store(c).add(true,"09:00","synthetic daily research")
  // A cancellation request to WorkManager need not have completed yet.
  // Revoke permission during memory access, before ChatTurn.run is invoked.
  MemoryProvider.before={assertTrue(r.setEnabled(ScheduleModule.ID,false));assertFalse(r.isEnabled(ScheduleModule.ID))}
  ChatTurn.calls=0
  try{ScheduledWorker(c,WorkerParameters(workDataOf("schedule_id" to entry.id))).doWork()}finally{MemoryProvider.before={}}
  assertEquals("After synchronous module revocation, no new model call may start",0,ChatTurn.calls)
 }
}
