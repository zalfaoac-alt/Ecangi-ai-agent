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
     * Anything that is not one of this backup's dated copies is never listed.
     */
    fun expired(names: Set<String>, id: ByteArray): List<String> {
        val dated = names.filter { it.startsWith(start(id)) }.mapNotNull { name ->
            runCatching { LocalDate.parse(name.removePrefix(start(id)).take(ISO_DAY)) }.getOrNull()
                ?.takeIf { name(id, it) == name }
        }.sortedDescending()
        val monthly = dated.groupBy { it.withDayOfMonth(1) }.toSortedMap(reverseOrder()).values.take(MONTHS)
            .map { it.min() }
        return (dated.drop(DAYS) - monthly.toSet()).map { name(id, it) }
    }

    /** One dated copy a day, read back like the others; older ones leave only after it is in place. */
    fun keep(id: ByteArray, sealed: ByteArray, place: MemoryBackupSlots.Place, day: LocalDate): Boolean {
        if (!place.keepsDays) return true
        val saved = MemoryBackupSlots.put(place, name(id, day), sealed)
        if (saved) expired(place.names(), id).forEach(place::delete)
        return saved
    }
}
