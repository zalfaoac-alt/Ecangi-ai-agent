package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class BackupHistoryTest {
    private val id = ByteArray(16) { 3 }
    private val today = LocalDate.of(2026, 12, 23)

    @Test fun aWeekOfDaysAndAYearOfMonthsStay() {
        val all = (0L..500L).map { BackupHistory.name(id, today.minusDays(it)) }.toSet()
        val kept = all - BackupHistory.expired(all, id).toSet()
        (0L..6L).forEach { assertTrue(BackupHistory.name(id, today.minusDays(it)) in kept) }
        (0L..11L).forEach { assertTrue(BackupHistory.name(id, today.withDayOfMonth(1).minusMonths(it)) in kept) }
        assertEquals(19, kept.size)
        assertTrue(BackupHistory.expired(kept, id).isEmpty())
    }

    @Test fun nothingButItsOwnDatedCopiesIsEverRemoved() {
        val other = BackupHistory.name(ByteArray(16) { 4 }, today.minusYears(3))
        val strangers = MemoryBackupSlots.names(id).toSet() + other + "Eagle-memory.eagle" + "photo.jpg" +
            BackupHistory.name(id, today.minusYears(3)).replace(".eagle", " (1).eagle")
        val dated = (0L..30L).map { BackupHistory.name(id, today.minusDays(it)) }
        assertTrue(BackupHistory.expired(strangers + dated, id).none { it in strangers })
    }

    @Test fun daysFromAClockThatWasAheadNeverPushOutTheRealOnes() {
        val ahead = (1L..20L).map { BackupHistory.name(id, today.plusYears(9).plusDays(it)) }
        val real = (0L..6L).map { BackupHistory.name(id, today.minusDays(it)) }
        val removed = BackupHistory.expired((ahead + real).toSet(), id, today)
        assertTrue(removed.none { it in real })
        assertTrue("future copies do not pile up either", removed.isNotEmpty())
    }

    @Test fun aClockThatFellBackRemovesNoLaterCopyOfTheLastWeek() {
        val real = (0L..6L).map { BackupHistory.name(id, today.minusDays(it)) }
        val wrong = (0L..9L).map { BackupHistory.name(id, LocalDate.of(1970, 1, 1).plusDays(it)) }
        val removed = BackupHistory.expired((real + wrong).toSet(), id, LocalDate.of(1970, 1, 10))
        assertTrue(removed.none { it in real })
        assertFalse(wrong.last() in removed)
    }

    @Test fun aBrokenCopyOfTheDayIsReplacedAndAGoodOneIsNot() {
        val files = mutableMapOf(BackupHistory.name(id, today) to byteArrayOf(1))
        val place = object : MemoryBackupSlots.Place {
            override val keepsDays = true
            override fun names() = files.keys.toSet()
            override fun read(name: String) = files[name]
            override fun write(name: String, bytes: ByteArray) { files[name] = bytes }
            override fun delete(name: String) { files.remove(name) }
        }
        fun keep(value: Byte) = BackupHistory.keep(id, byteArrayOf(value, value), place, today) { it.size == 2 }
        assertTrue(keep(5))
        assertEquals(5.toByte(), files.values.single()[0])
        assertTrue(keep(6))
        assertEquals(5.toByte(), files.values.single()[0])
    }

    @Test fun oldCopiesLeaveOnlyAfterTheNewOneIsInPlace() {
        val files = (1L..20L).associate { BackupHistory.name(id, today.minusDays(it)) to byteArrayOf(1) }.toMutableMap()
        val before = files.keys.toSet()
        var broken = true
        val place = object : MemoryBackupSlots.Place {
            override val keepsDays = true
            override fun names() = files.keys.toSet()
            override fun read(name: String) = files[name]
            override fun write(name: String, bytes: ByteArray) { files[name] = if (broken) bytes.copyOf(1) else bytes }
            override fun delete(name: String) { files.remove(name) }
        }
        val sealed = byteArrayOf(9, 9, 9)
        assertFalse(BackupHistory.keep(id, sealed, place, today))
        assertTrue(files.keys.containsAll(before))
        broken = false
        assertTrue(BackupHistory.keep(id, sealed, place, today))
        assertTrue(files.size < before.size)
    }
}
