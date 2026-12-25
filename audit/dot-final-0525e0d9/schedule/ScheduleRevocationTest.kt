package org.ecangi.agent.iaaa.schedule
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.cleanv2.ChatTurn
import android.content.Context
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.Assert.*
class ScheduleRevocationTest{
 @Test fun dailyWorkerMustNotDispatchAfterOwnerDisablesScheduleModule()=runBlocking<Unit>{
  val c=Context();val r=ModuleRegistry.forApp(c);val entry=ScheduledWorker.store(c).add(true,"09:00","synthetic daily research")
  assertTrue(r.isEnabled(ScheduleModule.ID));assertTrue(r.setEnabled(ScheduleModule.ID,false));assertFalse(r.isEnabled(ScheduleModule.ID));ChatTurn.calls=0
  ScheduledWorker(c,WorkerParameters(workDataOf("schedule_id" to entry.id))).doWork()
  assertEquals("Owner disabled schedule module; no daily model dispatch may occur",0,ChatTurn.calls)
 }
}
