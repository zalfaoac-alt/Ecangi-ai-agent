package org.ecangi.agent.iaaa.deepmemory

import java.time.LocalDate

/** Dated copies beside the two alternating ones: an unnoticed loss days or months ago can still be undone. */
internal object BackupHistory {
    private const val ISO_DAY = 10
    private const val DAYS = 7
    private const val MONTHS = 12

    private fun start(id: ByteArray) = MemoryBackupSlots.namespace(id) + "-day-"
    fun name(id: ByteArray, day: LocalDate) = "${start(id)}$day.eagle"

    /**
     * Pure: dated copies no longer needed. Kept: the newest [DAYS], and the first copy of each of the newest [MONTHS].
     * Anything that is not one of this backup's dated copies is never listed. The same number is kept again among the
     * copies up to [today]: days written while the phone's clock was ahead never push out the real ones, and a clock
     * that fell back never removes later copies.
     */
    fun expired(names: Set<String>, id: ByteArray, today: LocalDate = LocalDate.MAX): List<String> {
        val dated = names.filter { it.startsWith(start(id)) }.mapNotNull { name ->
            runCatching { LocalDate.parse(name.removePrefix(start(id)).take(ISO_DAY)) }.getOrNull()
                ?.takeIf { name(id, it) == name }
        }.sortedDescending()
        return (dated - kept(dated) - kept(dated.filter { it <= today })).map { name(id, it) }
    }

    private fun kept(newestFirst: List<LocalDate>): Set<LocalDate> = newestFirst.take(DAYS).toSet() +
        newestFirst.groupBy { it.withDayOfMonth(1) }.toSortedMap(reverseOrder()).values.take(MONTHS).map { it.min() }

    /**
     * One dated copy a day, read back like the others; older ones leave only after it is in place. A [good] copy of
     * that day is never written again: a second write that dies half way would destroy it.
     */
    fun keep(id: ByteArray, sealed: ByteArray, place: MemoryBackupSlots.Place, day: LocalDate,
             good: (ByteArray) -> Boolean = { runCatching { BackupEnvelope.header(it) }.isSuccess }): Boolean {
        if (!place.keepsDays) return true
        val saved = place.read(name(id, day))?.let(good) == true || MemoryBackupSlots.put(place, name(id, day), sealed)
        if (saved) expired(place.names(), id, day).forEach(place::delete)
        return saved
    }
}
