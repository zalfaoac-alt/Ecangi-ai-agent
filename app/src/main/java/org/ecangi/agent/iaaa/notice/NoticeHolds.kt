package org.ecangi.agent.iaaa.notice

import android.content.Context
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.QuietHours
import org.ecangi.agent.iaaa.deepmemory.BackupAlert
import org.ecangi.agent.iaaa.execution.ExecutionTasks
import org.ecangi.agent.iaaa.execution.TaskNotices
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.PromiseStatus
import org.ecangi.agent.iaaa.promises.PromiseStore
import org.ecangi.agent.iaaa.schedule.ReminderLinks
import org.ecangi.agent.iaaa.schedule.ScheduleStore
import org.ecangi.agent.iaaa.schedule.ScheduledWorker

/** Before a lost notice comes back: does what it says still hold today? (NTF-09, NTF-12, NTF-14) */
internal object NoticeHolds {
    /**
     * After a restart or an update: what he had not dealt with comes back, silently, if it still holds, and only for
     * the rest of its life (NTF-14). [only] = these postings and no others.
     */
    fun restore(context: Context, only: Set<String>? = null) {
        if (only == null) Notices.removeLegacy(context)
        val rows = runCatching { NoticeLedger.of(context).all() }.getOrDefault(emptyList())
            .filter { it.state == NoticeState.POSTED && (only == null || it.token in only) }
        val now = System.currentTimeMillis()
        rows.filter { NoticeRules.expired(it.kind, it.at, now) }.forEach { drop(context, it, Notices.EXPIRED) }
        // Looked up before the lock is taken: the stores of reminders and tasks have locks of their own.
        val snapshot = Notices.generations(context) ?: return
        val present = rows.filter { Notices.observed(it, snapshot) }.map { NoticeIdentity.of(it.key, it.id) }.toSet()
        val lost = NoticeRules.lost(rows, present, now)
        rows.filter { it.key.startsWith("synthetic-generation:") }.forEach { row ->
            android.util.Log.i("EAGLE_NOTICE_BOUNDARY", "RESTORE observed=${Notices.observed(row, snapshot)} " +
                "lost=${row in lost} staleVisible=${snapshot.containsKey(NoticeIdentity.of(row.key, row.id))}")
        }
        lost.forEach { row ->
            val held = back(context, row)
            when {
                held == null -> drop(context, row, "")
                NoticeSettings.sound(context, row.kind) == NoticeSound.OFF -> drop(context, row, Notices.OWNER_OFF)
                else -> again(context, held)
            }
        }
    }

    private fun drop(context: Context, row: NoticeLedger.Row, reason: String) =
        Notices.withdraw(context, row.key, row.id, reason) { it.token == row.token }

    /** One reconciliation of a confirmed stale occurrence only. Absence alone cannot prove it wasn't seen. */
    fun reconcile(context: Context, key: String, token: String) {
        val row = NoticeLedger.of(context).row(key)
        if (row == null || row.token != token || row.state != NoticeState.POSTED) return
        val snapshot = Notices.generations(context) ?: return
        if (Notices.observed(row, snapshot)) {
            NoticeGap.note(context, NoticeLedger.of(context).observe(key, token))
        } else if (snapshot.containsKey(NoticeIdentity.of(key, row.id))) {
            back(context, row)?.let { again(context, it, staleOnly = true) }
        }
    }

    private fun again(context: Context, row: NoticeLedger.Row, staleOnly: Boolean = false) = synchronized(Notices) {
        val latest = NoticeLedger.of(context).row(row.key)
        val snapshot = Notices.generations(context) ?: return@synchronized
        val now = System.currentTimeMillis()
        val choice = NoticeRules.sound(NoticeSettings.sound(context, row.kind), row.kind, QuietHours.now(context))
        val waits = latest?.token == row.token && latest.state == NoticeState.POSTED &&
            !NoticeRules.expired(row.kind, row.at, now) && choice != NoticeSound.OFF &&
            !Notices.observed(row, snapshot) &&
            (!staleOnly || snapshot.containsKey(NoticeIdentity.of(row.key, row.id)))
        val trace = row.key.startsWith("synthetic-generation:")
        if (trace) android.util.Log.i("EAGLE_NOTICE_BOUNDARY",
            "AGAIN latestSame=${latest?.token == row.token} posted=${latest?.state == NoticeState.POSTED} " +
                "expired=${NoticeRules.expired(row.kind, row.at, now)} off=${choice == NoticeSound.OFF} " +
                "observed=${Notices.observed(row, snapshot)} staleOnly=$staleOnly " +
                "present=${snapshot.containsKey(NoticeIdentity.of(row.key, row.id))} waits=$waits")
        if (waits && Notices.blocked(context, row.kind) == null) {
            val base = Notices.channel(context, row.kind)
            val result = Notices.show(context,
                Notice(row.kind, row.key, row.title, row.body, row.place, row.about, row.id, row.occasion, row.at),
                Notices.Look(if (!staleOnly || choice == NoticeSound.SILENT) QuietHours.silent(context, base) else base,
                    row.token, NoticeRules.left(row.kind, row.at, now)))
            if (trace) android.util.Log.i("EAGLE_NOTICE_BOUNDARY",
                "SHOW outcome=${result.outcome} staleOnly=$staleOnly silent=${!staleOnly || choice == NoticeSound.SILENT}")
        } else if (trace) android.util.Log.i("EAGLE_NOTICE_BOUNDARY", "NO_SHOW waits=$waits")
    }

    /** The row to show again, or null when its subject is over. What cannot be read now does not take a notice away. */
    fun back(context: Context, row: NoticeLedger.Row): NoticeLedger.Row? = runCatching {
        when (row.kind) {
            NoticeKind.REMINDER, NoticeKind.DAILY -> row.takeIf { reminder(context, it) }
            NoticeKind.PROMISES, NoticeKind.PROMISES_BRIEF -> promises(row, PromiseStore(context.filesDir).load())
            NoticeKind.BACKUP -> row.takeIf { BackupAlert.failing(context) }
            else -> row.takeUnless { it.place == NoticePlace.TASK && taskMovedOn(context, it) }
        }
    }.getOrDefault(row)

    private fun reminder(context: Context, row: NoticeLedger.Row): Boolean {
        val entry = ScheduledWorker.store(context).get(row.about)
        return holds(row, entry) && (entry == null || !ReminderLinks.finished(context, entry))
    }

    /** Pure: the notice of this very occasion, not cancelled, postponed or moved since. */
    fun holds(row: NoticeLedger.Row, entry: ScheduleStore.Entry?): Boolean = when {
        entry == null -> false
        entry.daily -> row.kind == NoticeKind.DAILY && entry.enabled &&
            row.occasion.isNotBlank() && entry.lastRun == row.occasion
        else -> row.kind == NoticeKind.REMINDER && row.occasion.isNotBlank() && entry.offer == row.occasion
    }

    /** Pure: an alert names several promises. If one changed since, its words are old: it only says that some wait. */
    fun promises(row: NoticeLedger.Row, all: List<PromiseRecord>): NoticeLedger.Row? = when {
        all.none { it.status == PromiseStatus.OPEN } -> null
        all.any { p -> p.track?.history.orEmpty().any { it.at > row.at } } ->
            row.copy(body = tr("تغيّر بعضها منذ هذا التنبيه. افتح إيجل لترى ما ينتظرك الآن."))
        else -> row
    }

    private fun taskMovedOn(context: Context, row: NoticeLedger.Row): Boolean =
        TaskNotices.old(listOf(row), ExecutionTasks.store(context).all(), ExecutionTasks.goals(context).all())
            .isNotEmpty()
}
