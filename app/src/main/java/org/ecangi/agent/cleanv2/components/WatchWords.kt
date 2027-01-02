package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.diag.Stamp
import org.ecangi.agent.iaaa.watch.Watch

/** Pure: what he reads of one watched subject. */
internal object WatchWords {
    private const val HOUR = 60

    fun pace(minutes: Int): String = when {
        minutes % Watch.DAY == 0 -> (minutes / Watch.DAY).let { if (it == 1) tr("كل يوم") else tr("كل %s أيام", it) }
        minutes % HOUR == 0 -> (minutes / HOUR).let { if (it == 1) tr("كل ساعة") else tr("كل %s ساعات", it) }
        else -> tr("كل %s دقيقة", minutes)
    }

    fun lines(w: Watch): List<String> = listOfNotNull(
        w.known?.words?.let { tr("الحال: %s", it) } ?: tr("لم أره بعد."),
        if (w.tellWhen.isBlank()) tr("أخبرك عند أي تغيّر.") else tr("أخبرك عندما: %s", w.tellWhen),
        pace(w.everyMinutes) + if (w.lookedAt == 0L) "" else " · " + tr("آخر نظرة: %s", Stamp.full(w.lookedAt)),
        if (w.until == 0L) null else tr("حتى: %s", Stamp.full(w.until)),
        if (w.misses == 0) null else tr("لم أستطع رؤيته في آخر %s من النظرات.", w.misses),
        if (w.on) null else tr("متوقف"))

    fun history(w: Watch): String = w.history.asReversed().joinToString("\n") { Stamp.full(it.at) + ": " + it.words }
}
