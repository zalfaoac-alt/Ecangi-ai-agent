package org.ecangi.agent.iaaa.schedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.Duration
import java.io.File
import java.nio.file.Files
class IndependentTimeRound02 {
    private val t=LocalDateTime.parse("2027-01-01T09:00")
    @Test fun compoundFrequencyCannotBypassMinimumGap() {
        val rule="FREQ=HOURLY;BYMINUTE=0,1"
        val normalized=Recurrence.normal(rule)
        val next=normalized?.let { Recurrence.next(it,t,t) }
        println("compound rule accepted=${normalized!=null} next=$next gapMinutes=${next?.let{Duration.between(t,it).toMinutes()}}")
        assertTrue("Minimum recurrence gap is one hour", normalized==null || next==null ||
            Duration.between(t,next)>=Duration.ofHours(1))
    }
    @Test fun acceptedLongFiniteSeriesDoesNotSilentlyEndAtSearchCap() {
        val rule="FREQ=HOURLY;COUNT=25000"
        val normalized=Recurrence.normal(rule)
        assertNotNull(normalized)
        val after=t.plusHours(20001)
        val next=Recurrence.next(normalized!!,t,after)
        val entry=ScheduleStore.Entry("a",false,after.toString(),"synthetic",repeat=normalized,anchor=t.toString())
        val afterDelivery=ReminderDelivery.settled(entry,ReminderDelivery.POSTED,after)
        println("count=25000 occurrence=20002 " +
            "expected=${after.plusHours(1)} actual=$next seriesEnabled=${afterDelivery.enabled}")
        assertEquals("Rule still has thousands of occasions",after.plusHours(1),next)
        assertTrue(afterDelivery.enabled)
        for (i in listOf(19999L, 20000L, 20001L, 24998L))
            assertEquals(t.plusHours(i+1), Recurrence.next(normalized,t,t.plusHours(i)))
        assertNull(Recurrence.next(normalized,t,t.plusHours(24999)))
    }
    @Test fun unacknowledgedMissCannotVanishOnTheNextSuccessfulReminder() {
        val dir=Files.createTempDirectory("r02").toFile()
        val f=File(dir,"s.json")
        val store=ScheduleStore(f)
        val e=store.add(false,t.toString(),"synthetic",tie=ScheduleStore.Tie(repeat="FREQ=DAILY"))
        store.update(e.id){ReminderDelivery.settled(it,"NOTIFICATIONS_DISABLED",t)}
        val afterReopen=ScheduleStore(f).get(e.id)!!
        assertTrue(afterReopen.missed)
        assertEquals("not_shown",afterReopen.lastStatus)
        ScheduleStore(f).update(e.id){ReminderDelivery.settled(it,ReminderDelivery.POSTED,t.plusDays(1))}
        val afterSuccess=ScheduleStore(f).get(e.id)!!
        println("miss retained after restart=${afterReopen.missed} without acknowledgment after next posted=${afterSuccess.missed}")
        assertTrue("Missed notification remains until owner acknowledges",afterSuccess.missed)
        assertEquals(t.toString(),afterSuccess.missedView().lastRun)
        assertEquals("NOTIFICATIONS_DISABLED",afterSuccess.missedView().lastResult)
        val twice=ReminderDelivery.settled(afterSuccess,"NOTIFICATIONS_DISABLED",t.plusDays(2))
        assertEquals(2,twice.missedCount)
        assertFalse("ack from stale dialog cannot erase new miss",twice.acknowledges(afterSuccess))
        assertTrue(twice.acknowledges(twice))
        assertFalse(twice.clearMiss().missed)
    }
    @Test fun staleRestartSnapshotCannotOverwriteNewerCompletedRun() {
        val dir=Files.createTempDirectory("r02").toFile(); val f=File(dir,"s.json"); val s=ScheduleStore(f)
        val e=s.add(true,"09:00","synthetic")
        val planned=t.toString()
        val snapshot=s.update(e.id){it.copy(plannedFor=planned)}!!
        val now=t.plusHours(4)
        assertEquals(DailyCatchUp.Decision.LOST,DailyCatchUp.decide(snapshot,now))
        // Another worker finishes while restart processing holds the older snapshot.
        val completed=s.update(e.id){it.copy(
            lastRun=now.toString(),lastStatus="ok",lastResult="SYNTHETIC_SUCCESS",missed=false)}!!
        DailyCatchUp.settle(ScheduleStore(f),snapshot,now) { _, _ -> error("unexpected run") }
        val actual=ScheduleStore(f).get(e.id)!!
        println("completed before stale settle=${completed.lastStatus}, after=${actual.lastStatus} lastRun=${actual.lastRun} result=${actual.lastResult}")
        assertEquals("Old restart snapshot may not erase newer success",completed,actual)
    }
    @Test fun controlsNormalHourlyAndAcknowledgedMissDoNotOverconstrain() {
        assertEquals(t.plusHours(1),Recurrence.next("FREQ=HOURLY",t,t))
        val e=ScheduleStore.Entry("a",false,t.toString(),"synthetic",repeat="FREQ=DAILY;COUNT=2",anchor=t.toString())
        assertTrue(ReminderDelivery.settled(e,"NOTIFICATIONS_DISABLED",t).missed)
        assertFalse(ReminderDelivery.settled(e,ReminderDelivery.POSTED,t.plusDays(1)).enabled)
    }
}
