package org.ecangi.agent.iaaa

import org.ecangi.agent.cleanv2.tr
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * The usage record only tells him what was used; the money limit is kept elsewhere. While memory takes no writes (a
 * restore he has not finished, a lost record, a locked key) his questions still go out, and an empty file beside the
 * record says for good that calls of that day are missing from it. When even that cannot be written, nothing is sent.
 */
internal object UsageUncounted {
    private const val SUFFIX = ".uncounted-"

    /** Shown to him when nothing at all can be written, so nothing is sent. */
    fun refused(): String =
        tr("لم أرسل السؤال: سجل الاستهلاك على هاتفك لا يُفتح الآن. أعد المحاولة، وإن تكرر ذلك فافتح صفحة الذاكرة واختر الاسترجاع من نسخة أو البدء من جديد.")

    /** One mark is enough for a day. Throws when it cannot be made durable. */
    fun mark(file: File, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()) {
        val dir = checkNotNull(file.absoluteFile.parentFile)
        val day = day(now, zone)
        if (dir.listFiles().orEmpty().any { f -> time(file, f)?.let { day(it, zone) == day } == true }) return
        StorageRecovery.writeAtomically(File(dir, file.name + SUFFIX + now), "")
    }

    /** When [candidate] is a mark of [file], the moment it was made. */
    fun time(file: File, candidate: File): Long? =
        candidate.name.takeIf { it.startsWith(file.name + SUFFIX) }?.removePrefix(file.name + SUFFIX)?.toLongOrNull()

    private fun day(at: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
}
