package org.ecangi.agent.iaaa.schedule

import org.ecangi.agent.iaaa.StorageRecovery
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDateTime
import java.time.LocalTime

class ScheduleStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private companion object { const val KEY_BYTES = 32 }

    @Test fun dailyTimesRollToTomorrow() {
        val now = LocalDateTime.of(2026, 11, 27, 13, 0)
        assertEquals(LocalDateTime.of(2026, 11, 28, 7, 0), ScheduleStore.nextDaily(now, LocalTime.of(7, 0)))
        assertEquals(LocalDateTime.of(2026, 11, 27, 18, 30), ScheduleStore.nextDaily(now, LocalTime.of(18, 30)))
        assertEquals(LocalTime.of(7, 5), ScheduleStore.timeOfDay("7:05"))
    }

    @Test fun cancellingKeepsTheEntry() {
        val s = ScheduleStore(File(tmp.root, "s.json"))
        val e = s.add(true, "07:00", "الطقس وسعر الدولار")
        s.update(e.id) { it.copy(enabled = false) }
        val again = ScheduleStore(File(tmp.root, "s.json")).all()
        assertEquals(1, again.size); assertFalse(again[0].enabled)
    }

    @Test fun weekDaysAreUnderstoodInThreeLanguages() {
        assertEquals("1,4", ScheduleStore.parseDays("mon, thu"))
        assertEquals("1,4", ScheduleStore.parseDays("الاثنين، الخميس"))
        assertEquals("5", ScheduleStore.parseDays("vendredi"))
        assertEquals("", ScheduleStore.parseDays(""))
    }

    @Test fun weeklyRunsLandOnTheChosenDays() {
        val fri = LocalDateTime.of(2026, 11, 27, 13, 0)  // a Friday
        assertEquals(LocalDateTime.of(2026, 11, 30, 7, 0), ScheduleStore.nextOn(fri, LocalTime.of(7, 0), setOf(1)))
        assertEquals(LocalDateTime.of(2026, 11, 28, 7, 0), ScheduleStore.nextOn(fri, LocalTime.of(7, 0), emptySet()))
    }

    @Test fun naturalWeekDayPhrasing() {
        assertEquals("1,4", ScheduleStore.parseDays("الاثنين والخميس"))
        assertEquals("1", ScheduleStore.parseDays("الإثنين"))
        assertEquals("1,2,3,4,5", ScheduleStore.parseDays("weekdays"))
        assertEquals("", ScheduleStore.parseDays("sometimes"))
    }

    @Test fun aDamagedListComesBackFromThePreviousVersionAndATotalLossIsReported() {
        val key = javax.crypto.spec.SecretKeySpec(ByteArray(KEY_BYTES) { it.toByte() }, "AES")
        DeviceKey.override = { key }
        try {
            StorageRecovery.takeNotes()
            val file = File(tmp.root, "d.json")
            val s = ScheduleStore(file)
            s.add(false, "2026-12-30T09:00", "first")
            s.add(false, "2026-12-31T09:00", "second")
            file.writeBytes(SecureJson.encode("""[{"text":"no id"}]"""))
            assertEquals(listOf("first"), ScheduleStore(file).all().map { it.text })
            assertTrue(StorageRecovery.takeNotes().isEmpty())

            File(file.path + ".prev").writeBytes(SecureJson.encode("not a list"))
            assertTrue(ScheduleStore(file).all().isEmpty())
            assertTrue(StorageRecovery.takeNotes().single().contains("reminders"))
            assertTrue("kept, never deleted", tmp.root.list().orEmpty().any { it.startsWith("d.json.damaged-") })
            assertTrue(ScheduleStore(file).all().isEmpty())
            assertTrue("told once", StorageRecovery.takeNotes().isEmpty())
        } finally { DeviceKey.override = null; SecureJson.setAside = null; SecureJson.recovered = null }
    }

    @Test fun aMissedReminderStaysUntilHeHasSeenIt() {
        val s = ScheduleStore(java.io.File(tmp.root, "m.json"))
        val e = s.add(daily = false, time = "2026-11-28T09:00", text = "موعد")
        s.update(e.id) { it.copy(enabled = false, missed = true) }
        repeat(3) { assertTrue(s.all().single().missed) }                       // reading it never clears it
        s.update(e.id) { it.copy(missed = false) }                              // acknowledge
        assertFalse(s.all().single().missed)
    }

    /** Dot, NTF-R1: one occasion is postponed once, whatever button is pressed again. */
    @Test fun cancellingAndRegisteringTheSameReminderHaveASingleOrdering() {
        val file = File(tmp.root, "schedules.json")
        val first = ScheduleStore(file)
        val other = ScheduleStore(file)
        val reminder = first.add(false, "2027-01-01T08:00", "synthetic")
        val inRegistration = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val unit = java.util.concurrent.TimeUnit.SECONDS
        val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            val registered = pool.submit {
                first.confirmAndRegister(reminder) {
                    inRegistration.countDown()
                    check(release.await(8, unit))
                }
            }
            assertTrue(inRegistration.await(5, unit))
            val cancellationStarted = java.util.concurrent.CountDownLatch(1)
            val cancellation = pool.submit { cancellationStarted.countDown()
                other.update(reminder.id) { it.copy(enabled = false) } }
            assertTrue(cancellationStarted.await(5, unit))
            release.countDown()
            registered.get(5, unit); cancellation.get(5, unit)
            assertFalse(other.get(reminder.id)!!.enabled)
            var stale = false
            assertTrue(runCatching { first.confirmAndRegister(reminder) { stale = true } }.isFailure)
            assertFalse(stale)
        } finally { release.countDown(); pool.shutdownNow() }
    }

    @Test fun anOccasionIsTakenOnceAndAnOlderOneNotAtAll() {
        val store = ScheduleStore(File(tmp.root, "again.json"))
        val e = store.add(false, "2027-01-05T09:00", "x", tie = ScheduleStore.Tie("FREQ=DAILY"))
        assertEquals(null, store.again(e.id, "", "2027-01-04T09:10", ""))
        store.update(e.id) { it.copy(offer = "2027-01-04T09:00") }
        assertEquals(null, store.again(e.id, "2027-01-03T09:00", "2027-01-04T09:10", ""))
        val later = store.again(e.id, "2027-01-04T09:00", "2027-01-04T09:10", "task:t1")
        assertEquals("2027-01-04T09:10" to "task:t1", later?.time to later?.about)
        assertEquals(null, store.again(e.id, "2027-01-04T09:00", "2027-01-04T09:10", ""))
        assertEquals(listOf(e, later), store.all())
    }
}
