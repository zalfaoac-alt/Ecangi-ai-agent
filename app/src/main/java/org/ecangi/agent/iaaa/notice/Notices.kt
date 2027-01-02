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
import java.util.UUID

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

/** [recorded] false = Android's answer stands, but the record of it is not on the phone's storage yet. */
internal data class NoticeResult(
    val outcome: NoticeOutcome, val reason: String = "", val recorded: Boolean = true
) {
    /** A submission request, or an exact prior occurrence. A void notify call is not presentation proof. */
    val delivered: Boolean get() = outcome == NoticeOutcome.POSTED || outcome == NoticeOutcome.REPEATED
}

/** The one door through which Eagle speaks outside the app: his choices, quiet hours, privacy, no repeats, a record. */
internal object Notices {
    const val OWNER_OFF = "OWNER_SWITCHED_OFF"
    const val EXPIRED = "EXPIRED"
    private const val PREVIEW = 200
    private const val LONGEST = 3000
    private const val GENERATION = "eagle.notice.generation"
    const val PRESENTED = "PRESENTATION_OBSERVED"
    const val UNCONFIRMED = "PRESENTATION_UNCONFIRMED"

    /** How one posting is dressed: its channel, its token, how long it lives, and what a kind adds of its own. */
    class Look(
        val channel: String, val token: String, val life: Long, val dress: (Notification.Builder) -> Unit = {}
    )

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
            val base = channel(context, notice.kind)
            // A ledger that cannot be opened right now never keeps a notice from him.
            val ledger = NoticeLedger.of(context)
            val earlier = ledger.row(notice.key)
            val token = UUID.randomUUID().toString()
            val mark = NoticeRules.mark(notice.title, notice.body, notice.occasion)
            val refusal = blocked(context, notice.kind)
            val active = if (earlier?.state == NoticeState.POSTED) generations(context) else emptyMap()
            // A failed snapshot is not proof either of delivery or of loss. Keep the waiting record intact.
            val waitingForSameMark = earlier?.mark == mark && earlier?.state == NoticeState.POSTED
            val maySubmit = sound != NoticeSound.OFF && refusal == null
            if (maySubmit && waitingForSameMark && active == null)
                return@synchronized NoticeResult(NoticeOutcome.BLOCKED, "NOTIFICATION_STATUS_UNAVAILABLE", false)
            val result = when {
                sound == NoticeSound.OFF -> NoticeResult(NoticeOutcome.OFF, OWNER_OFF)
                refusal != null -> NoticeResult(NoticeOutcome.BLOCKED, refusal)
                NoticeRules.repeated(notice.kind, mark, earlier, earlier != null && observed(earlier, active), now) ->
                    NoticeResult(NoticeOutcome.REPEATED)
                else -> show(context, notice, Look(
                    if (sound == NoticeSound.SILENT) QuietHours.silent(context, base) else base,
                    token, notice.kind.life, dress))
            }
            if (result.outcome == NoticeOutcome.REPEATED || notice.kind.level == NoticeLevel.PROGRESS) result
            else result.copy(
                recorded = NoticeGap.note(context, ledger.put(record(notice, mark, result, now).copy(token = token))))
                .also { if (it.outcome == NoticeOutcome.POSTED) NoticeCare.requested(notice.key, token) }
        }

    /** Pure: the line of the ledger; only a notice that waits for him keeps its words. */
    fun record(notice: Notice, mark: String, result: NoticeResult, now: Long): NoticeLedger.Row {
        val state = when (result.outcome) {
            NoticeOutcome.POSTED, NoticeOutcome.REPEATED -> NoticeState.POSTED
            NoticeOutcome.OFF -> NoticeState.OFF
            NoticeOutcome.BLOCKED -> NoticeState.BLOCKED
        }
        val waits = state == NoticeState.POSTED
        return NoticeLedger.Row(notice.key, notice.kind, notice.id, mark, state, now, if (waits) UNCONFIRMED else
            result.reason,
            if (waits) notice.title else "", if (waits) notice.body.take(LONGEST) else "", notice.place, notice.about,
            notice.occasion)
    }

    /** Posts it as it is told, with no question asked: for [post] and for what comes back. */
    fun show(context: Context, notice: Notice, look: Look): NoticeResult {
        context.getSystemService(NotificationManager::class.java)
            .notify(NoticeIdentity.tag(notice.key), notice.id, built(context, notice, look))
        return NoticeResult(NoticeOutcome.POSTED)
    }

    /** The lasting notice Android asks for while work runs in front of it; null when he switched that kind off. */
    fun lasting(context: Context, notice: Notice, dress: (Notification.Builder) -> Unit): Notification? {
        val sound = NoticeRules.sound(NoticeSettings.sound(context, notice.kind), notice.kind, QuietHours.now(context))
        if (sound == NoticeSound.OFF) return null
        val base = channel(context, notice.kind)
        return built(context, notice, Look(if (sound == NoticeSound.SILENT) QuietHours.silent(context, base) else base,
            notice.key, 0, dress))
    }

    private fun built(context: Context, notice: Notice, look: Look): Notification {
        val used = look.channel
        val tap = NoticeOpen.Tap(notice.key, look.token)
        // Each posting has its own intents: Android would otherwise hand the newer one's to the older notice.
        val code = look.token.hashCode()
        val privacy = NoticeSettings.privacy(context)
        val hidden = tr("افتح إيجل لتقرأه")
        val worded = privacy != NoticePrivacy.WORDLESS
        // On a locked screen the kind is enough; the title may hold his own words.
        val covered = Notification.Builder(context, used).setSmallIcon(icon(notice.kind)).setContentTitle("Eagle")
            .setContentText(if (notice.kind in RUNNING) tr("العمل مستمر") else notice.kind.label).build()
        val text = if (worded) notice.body else hidden
        val builder = Notification.Builder(context, used).setSmallIcon(icon(notice.kind)).setAutoCancel(true)
            .setCategory(category(notice.kind))
        if (notice.at > 0) builder.setWhen(notice.at).setShowWhen(true)
        if (look.life > 0) builder.setTimeoutAfter(look.life)
        if (notice.kind == NoticeKind.REMINDER)
            ReminderActions.attach(context, builder, notice.about, notice.occasion)
        look.dress(builder)
        // Last, so that nothing a kind adds can say more than he allowed.
        builder.setContentTitle(if (worded) notice.title else notice.kind.label).setContentText(text.take(PREVIEW))
            .setStyle(Notification.BigTextStyle().bigText(text.take(LONGEST)))
            .setVisibility(visibility(notice.kind, privacy)).setPublicVersion(covered)
            .setContentIntent(PendingIntent.getActivity(context, code,
                NoticeOpen.intent(context, tap, notice.place, notice.about)
                    .setData(android.net.Uri.parse("eagle-notice:${look.token}")), FLAGS))
            .setDeleteIntent(PendingIntent.getBroadcast(context, code, NoticeSwept.intent(context, tap).setData(
                android.net.Uri.parse("eagle-notice:${look.token}")), FLAGS))
        // The OS may silently shed an update. An older notification with this tag/id is not this occurrence.
        builder.addExtras(android.os.Bundle().apply { putString(GENERATION, generation(look.token)) })
        return builder.build()
    }

    /**
     * What it speaks of is over: it leaves the screen and the record says so (NTF-09, NTF-12). With [only], a newer
     * notice that took its place in the meantime stays. False = the record of it is not on the phone's storage yet.
     */
    fun withdraw(
        context: Context, key: String, id: Int = key.hashCode() and Int.MAX_VALUE, reason: String = "",
        only: (NoticeLedger.Row) -> Boolean = { true }
    ): Boolean = synchronized(this) {
        val ledger = NoticeLedger.of(context)
        val row = ledger.row(key)
        if (row != null && !only(row)) return@synchronized true
        context.getSystemService(NotificationManager::class.java)?.cancel(NoticeIdentity.tag(key), id)
        NoticeGap.note(context, ledger.close(key, NoticeState.WITHDRAWN, reason = reason))
    }

    /** He tapped or swept this very posting; an older one says nothing about the newer. */
    fun closed(context: Context, tap: NoticeOpen.Tap, state: NoticeState): Boolean =
        NoticeGap.note(context, NoticeLedger.of(context).close(tap.key, state, tap.token))

    /** Tries again to write what the record still owes. */
    fun settle(context: Context): Boolean = NoticeGap.note(context, NoticeLedger.of(context).settle())

    fun showing(context: Context): Set<NoticeIdentity> = runCatching {
        context.getSystemService(NotificationManager::class.java).activeNotifications
            .mapNotNull { n -> n.tag?.takeIf(NoticeIdentity::owned)?.let { NoticeIdentity(it, n.id) } }.toSet()
    }.getOrDefault(emptySet())

    private fun generation(token: String): String = NoticeIdentity.tag(token)

    /** Only own notification metadata; null means the observation failed, not that nothing is present. */
    internal fun generations(context: Context): Map<NoticeIdentity, String?>? = runCatching {
        context.getSystemService(NotificationManager::class.java).activeNotifications.mapNotNull { n ->
            n.tag?.takeIf(NoticeIdentity::owned)?.let {
                NoticeIdentity(it, n.id) to n.notification.extras.getString(GENERATION)
            }
        }.toMap()
    }.getOrNull()

    internal fun observed(row: NoticeLedger.Row, snapshot: Map<NoticeIdentity, String?>?): Boolean =
        row.token.isNotBlank() && snapshot?.get(NoticeIdentity.of(row.key, row.id)) == generation(row.token)

    /** Old untagged notifications cannot establish an identity. Retire them before replaying the durable rows. */
    fun removeLegacy(context: Context) = synchronized(this) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return@synchronized
        val channels = NoticeKind.entries.flatMap { listOf(it.channel, QuietHours.twin(it.channel)) }.toSet()
        runCatching {
            manager.activeNotifications.filter { it.tag == null && it.notification.channelId in channels }
                .forEach { manager.cancel(it.id) }
        }
    }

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

    private val RUNNING = setOf(NoticeKind.PROGRESS, NoticeKind.WORK_NEWS)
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
    NoticeKind.NEEDS_YOU, NoticeKind.TASKS, NoticeKind.PROGRESS, NoticeKind.WORK_NEWS ->
        android.R.drawable.ic_popup_sync
    NoticeKind.OVERNIGHT -> android.R.drawable.ic_menu_agenda
    else -> android.R.drawable.ic_popup_reminder
}
