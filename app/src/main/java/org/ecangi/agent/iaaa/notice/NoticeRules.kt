package org.ecangi.agent.iaaa.notice

import java.security.MessageDigest

/** His choice for one kind of notice. */
internal enum class NoticeSound { SOUND, SILENT, OFF }

/** How much a notice says outside Eagle. */
internal enum class NoticePrivacy {
    /** The words show, and are hidden on a locked screen when the phone is set to hide sensitive content. */
    PHONE,
    /** No notice ever carries the words, whatever the phone's setting is: they are read inside Eagle. */
    WORDLESS,
    /** Nothing at all on a locked screen. */
    UNSEEN
}

/** The rules of delivery, without Android: quiet, repeated, expired. */
internal object NoticeRules {
    private const val MARK_LENGTH = 24

    /** What really happens now: his choice, made silent by quiet hours unless he asked for this notice himself. */
    fun sound(choice: NoticeSound, kind: NoticeKind, quietNow: Boolean): NoticeSound = when {
        choice == NoticeSound.OFF && kind.canBeOff -> NoticeSound.OFF
        choice != NoticeSound.SOUND || (quietNow && !kind.asked) -> NoticeSound.SILENT
        else -> NoticeSound.SOUND
    }

    /** The words of a notice as a short mark: enough to know the same one again, useless for reading it. */
    fun mark(title: String, body: String, occasion: String = ""): String =
        MessageDigest.getInstance("SHA-256").digest("$title\u0000$body\u0000$occasion".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }.take(MARK_LENGTH)

    /**
     * Was this already said? Seen or swept away counts as said for [NoticeKind.again]. One that Android lost before he
     * dealt with it (a restart, an update) was not: it may be shown again.
     */
    fun repeated(kind: NoticeKind, mark: String, earlier: NoticeLedger.Row?, showing: Boolean, now: Long): Boolean {
        if (earlier == null || earlier.mark != mark || kind.again == 0L) return false
        val said = earlier.state == NoticeState.OPENED || earlier.state == NoticeState.DISMISSED ||
            (earlier.state == NoticeState.POSTED && showing)
        return said && (now < earlier.at || earlier.at >= 0L && now - earlier.at < kind.again)
    }

    fun expired(kind: NoticeKind, at: Long, now: Long): Boolean = kind.life > 0 && now - at >= kind.life

    /** What is left of its life, counted from when it was first said: shown again, it does not live longer. */
    fun left(kind: NoticeKind, at: Long, now: Long): Long =
        if (kind.life == 0L) 0 else (at + kind.life - now).coerceIn(1, kind.life)

    /** What a restart took away before he dealt with it, and still holds. */
    fun lost(rows: List<NoticeLedger.Row>, showing: Set<NoticeIdentity>, now: Long): List<NoticeLedger.Row> = rows.filter {
        it.state == NoticeState.POSTED && it.kind.level != NoticeLevel.PROGRESS && it.body.isNotEmpty() &&
            NoticeIdentity.of(it.key, it.id) !in showing && !expired(it.kind, it.at, now)
    }
}
