package org.ecangi.agent.iaaa.notice

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.QuietHours
import org.ecangi.agent.iaaa.schedule.ReminderActions

/** One notice. [key] names what it is about: a newer notice with the same key takes the place of the older one. */
internal data class Notice(
    val kind: NoticeKind, val key: String, val title: String, val body: String,
    val place: NoticePlace = NoticePlace.CHAT, val about: String = "",
    val id: Int = key.hashCode() and Int.MAX_VALUE,
    /** Tells two occasions with the same words apart, such as today's and tomorrow's reminder. */
    val occasion: String = "",
    /** The moment it speaks of, when that is not now. */
    val at: Long = 0
)

internal enum class NoticeOutcome { POSTED, REPEATED, OFF, BLOCKED }

internal data class NoticeResult(val outcome: NoticeOutcome, val reason: String = "") {
    /** He has it, or had it already: nothing is owed to him. */
    val delivered: Boolean get() = outcome == NoticeOutcome.POSTED || outcome == NoticeOutcome.REPEATED
}

/** The one door through which Eagle speaks outside the app: his choices, quiet hours, privacy, no repeats, a record. */
internal object Notices {
    const val OWNER_OFF = "OWNER_SWITCHED_OFF"
    private const val PREVIEW = 200
    private const val LONGEST = 3000

    /** Why Android would not show it now, or null. His switch in the phone's settings holds for the silent twin too. */
    fun blocked(context: Context, kind: NoticeKind): String? {
        val manager = context.getSystemService(NotificationManager::class.java)
        val denied = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        return when {
            manager == null -> "NOTIFICATION_SERVICE_UNAVAILABLE"
            denied -> "POST_NOTIFICATIONS_DENIED"
            !manager.areNotificationsEnabled() -> "NOTIFICATIONS_DISABLED"
            listOf(kind.channel, QuietHours.twin(kind.channel)).any {
                manager.getNotificationChannel(it)?.importance == NotificationManager.IMPORTANCE_NONE
            } -> if (kind == NoticeKind.REMINDER) "REMINDER_CHANNEL_DISABLED" else "CHANNEL_DISABLED"
            else -> null
        }
    }

    fun post(context: Context, notice: Notice, dress: (Notification.Builder) -> Unit = {}): NoticeResult =
        synchronized(this) {
            val now = System.currentTimeMillis()
            val sound = NoticeRules.sound(NoticeSettings.sound(context, notice.kind), notice.kind,
                 QuietHours.now(context))
            channel(context, notice.kind)
            // A ledger that cannot be opened right now never keeps a notice from him.
            val ledger = NoticeLedger.of(context)
            val earlier = runCatching { ledger.row(notice.key) }.getOrNull()
            val mark = NoticeRules.mark(notice.title, notice.body, notice.occasion)
            val refusal = blocked(context, notice.kind)
            val result = when {
                sound == NoticeSound.OFF -> NoticeResult(NoticeOutcome.OFF, OWNER_OFF)
                refusal != null -> NoticeResult(NoticeOutcome.BLOCKED, refusal)
                NoticeRules.repeated(notice.kind, mark, earlier, notice.id in showing(context), now) ->
                    NoticeResult(NoticeOutcome.REPEATED)
                else -> show(context, notice, sound, dress)
            }
            if (result.outcome != NoticeOutcome.REPEATED && notice.kind.level != NoticeLevel.PROGRESS)
                runCatching { ledger.put(record(notice, mark, result, now)) }
            result
        }

    /** Pure: the line of the ledger; only a notice that waits for him keeps its words. */
    fun record(notice: Notice, mark: String, result: NoticeResult, now: Long): NoticeLedger.Row {
        val state = when (result.outcome) {
            NoticeOutcome.POSTED, NoticeOutcome.REPEATED -> NoticeState.POSTED
            NoticeOutcome.OFF -> NoticeState.OFF
            NoticeOutcome.BLOCKED -> NoticeState.BLOCKED
        }
        val waits = state == NoticeState.POSTED
        return NoticeLedger.Row(notice.key, notice.kind, notice.id, mark, state, now, result.reason,
            if (waits) notice.title else "", if (waits) notice.body.take(LONGEST) else "", notice.place, notice.about)
    }

    private fun show(
        context: Context, notice: Notice, sound: NoticeSound, dress: (Notification.Builder) -> Unit
    ): NoticeResult {
        val base = channel(context, notice.kind)
        val used = if (sound == NoticeSound.SILENT) QuietHours.silent(context, base) else base
        val privacy = NoticeSettings.privacy(context)
        val hidden = tr("افتح إيجل لتقرأه")
        val worded = privacy != NoticePrivacy.WORDLESS
        // On a locked screen the kind is enough; the title may hold his own words.
        val covered = Notification.Builder(context, used).setSmallIcon(icon(notice.kind)).setContentTitle("Eagle")
            .setContentText(notice.kind.label).build()
        val text = if (worded) notice.body else hidden
        val builder = Notification.Builder(context, used).setSmallIcon(icon(notice.kind))
            .setContentTitle(if (worded) notice.title else notice.kind.label).setContentText(text.take(PREVIEW))
            .setStyle(Notification.BigTextStyle().bigText(text.take(LONGEST))).setAutoCancel(true)
            .setCategory(category(notice.kind))
            .setVisibility(visibility(notice.kind, privacy)).setPublicVersion(covered)
            .setContentIntent(PendingIntent.getActivity(context, notice.id,
                NoticeOpen.intent(context, notice.key, notice.place, notice.about), FLAGS))
            .setDeleteIntent(PendingIntent.getBroadcast(context, notice.id,
                NoticeSwept.intent(context, notice.key), FLAGS))
        if (notice.at > 0) builder.setWhen(notice.at).setShowWhen(true)
        if (notice.kind.life > 0) builder.setTimeoutAfter(notice.kind.life)
        if (notice.kind == NoticeKind.REMINDER) ReminderActions.attach(context, builder, notice.about)
        dress(builder)
        context.getSystemService(NotificationManager::class.java).notify(notice.id, builder.build())
        return NoticeResult(NoticeOutcome.POSTED)
    }

    /** What it speaks of is over: it leaves the screen and the record says so (NTF-09, NTF-12). */
    fun withdraw(context: Context, key: String, id: Int = key.hashCode() and Int.MAX_VALUE) {
        context.getSystemService(NotificationManager::class.java)?.cancel(id)
        runCatching { NoticeLedger.of(context).close(key, NoticeState.WITHDRAWN) }
    }

    fun closed(context: Context, key: String, state: NoticeState) {
        runCatching { NoticeLedger.of(context).close(key, state) }
    }

    /** After a restart or an update: what he had not dealt with comes back, silently and in its own words (NTF-14). */
    fun restore(context: Context) = synchronized(this) {
        val rows = runCatching { NoticeLedger.of(context).all() }.getOrDefault(emptyList())
        NoticeRules.lost(rows, showing(context), System.currentTimeMillis()).forEach { row ->
            val off = NoticeSettings.sound(context, row.kind) == NoticeSound.OFF
            if (!off && blocked(context, row.kind) == null) {
                val back = Notice(row.kind, row.key, row.title, row.body, row.place, row.about, row.id, at = row.at)
                show(context, back, NoticeSound.SILENT) {}
            }
        }
    }

    fun showing(context: Context): Set<Int> = runCatching {
        context.getSystemService(NotificationManager::class.java).activeNotifications.map { it.id }.toSet()
    }.getOrDefault(emptySet())

    /** The kind's channel, in Eagle's language, under "needs you" or "to know". */
    fun channel(context: Context, kind: NoticeKind): String {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return kind.channel
        val group = if (kind.level == NoticeLevel.ALERT) "eagle_alerts" else "eagle_information"
        val name = if (kind.level == NoticeLevel.ALERT) tr("تنبيهات تحتاجك") else tr("للعلم فقط")
        manager.createNotificationChannelGroup(NotificationChannelGroup(group, name))
        manager.createNotificationChannel(NotificationChannel(kind.channel, kind.label, kind.level.importance)
            .apply { this.group = group })
        return kind.channel
    }

    fun visibility(kind: NoticeKind, privacy: NoticePrivacy): Int = when {
        // These two never show on a locked screen, whatever he chose for the others.
        kind == NoticeKind.PREDICTIVE || kind == NoticeKind.RADAR -> Notification.VISIBILITY_SECRET
        privacy == NoticePrivacy.UNSEEN -> Notification.VISIBILITY_SECRET
        else -> Notification.VISIBILITY_PRIVATE
    }

    private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
}

private fun category(kind: NoticeKind) = when {
    kind == NoticeKind.REMINDER -> Notification.CATEGORY_REMINDER
    kind.level == NoticeLevel.PROGRESS -> Notification.CATEGORY_PROGRESS
    kind.level == NoticeLevel.ALERT -> Notification.CATEGORY_RECOMMENDATION
    else -> Notification.CATEGORY_STATUS
}

private fun icon(kind: NoticeKind) = when (kind) {
    NoticeKind.BACKUP -> android.R.drawable.stat_notify_error
    NoticeKind.NEEDS_YOU, NoticeKind.TASKS, NoticeKind.PROGRESS -> android.R.drawable.ic_popup_sync
    NoticeKind.OVERNIGHT -> android.R.drawable.ic_menu_agenda
    else -> android.R.drawable.ic_popup_reminder
}
