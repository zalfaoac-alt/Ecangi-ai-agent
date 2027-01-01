package org.ecangi.agent.iaaa.notice

import android.app.NotificationManager
import android.content.Context
import org.ecangi.agent.iaaa.QuietHours

/** A stricter choice holds at once: what is on the screen now obeys it too (NTF-02, NTF-08). */
internal object NoticeRedress {
    /**
     * Every notice of Eagle leaves the screen first; those that still hold then come back as he chose, without a sound.
     * If anything fails in between, the words stay hidden: that is the safe side.
     */
    fun privacy(context: Context) = synchronized(Notices) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return@synchronized
        val shown = runCatching { manager.activeNotifications.toList() }.getOrDefault(emptyList())
        val rows = NoticeLedger.of(context).let { runCatching { it.all() }.getOrDefault(emptyList()) }
        manager.cancelAll()
        val identities = shown.mapNotNull { n -> n.tag?.takeIf(NoticeIdentity::owned)?.let { NoticeIdentity(it, n.id) } }.toSet()
        // Untagged records from previous versions cannot distinguish colliding keys: replay all still-waiting
        // candidates.
        val legacy = shown.filter { it.tag == null }.map { it.id }.toSet()
        NoticeCare.hidden(waiting(rows, identities) + rows.filter {
            it.state == NoticeState.POSTED && it.id in legacy
        }.map { it.token })
    }

    /** Pure: the postings that were on the screen, by token. */
    fun waiting(rows: List<NoticeLedger.Row>, shown: Set<NoticeIdentity>): Set<String> =
        rows.filter { it.state == NoticeState.POSTED && NoticeIdentity.of(it.key, it.id) in shown }.map { it.token }.toSet()

    /** He switched this kind off: what it is showing goes, and the record says why. */
    fun off(context: Context, kind: NoticeKind) = synchronized(Notices) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val channels = setOf(kind.channel, QuietHours.twin(kind.channel))
        runCatching { manager.activeNotifications.filter { it.notification.channelId in channels && (it.tag == null || NoticeIdentity.owned(it.tag)) } }
            .getOrDefault(emptyList()).forEach { manager.cancel(it.tag, it.id) }
        runCatching { NoticeLedger.of(context).all() }.getOrDefault(emptyList())
            .filter { it.kind == kind && it.state == NoticeState.POSTED }
            .forEach { row -> Notices.withdraw(context, row.key, row.id, Notices.OWNER_OFF) }
    }
}
