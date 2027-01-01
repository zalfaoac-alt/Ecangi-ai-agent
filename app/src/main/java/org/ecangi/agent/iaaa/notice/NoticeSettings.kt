package org.ecangi.agent.iaaa.notice

import android.content.Context

/** His choices for notices (NTF-02), on this phone only. */
internal object NoticeSettings {
    const val PREFS = "eagle_notices"
    private const val PRIVACY = "privacy"

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun sound(context: Context, kind: NoticeKind): NoticeSound =
        read(prefs(context).getString(kind.name, null), kind)

    /** Switching a kind off also takes away what it is showing now. */
    fun set(context: Context, kind: NoticeKind, sound: NoticeSound) {
        prefs(context).edit().putString(kind.name, sound.name).apply()
        if (sound == NoticeSound.OFF && kind.canBeOff) NoticeRedress.off(context, kind)
    }

    fun privacy(context: Context): NoticePrivacy = prefs(context).getString(PRIVACY, null)
        .let { saved -> NoticePrivacy.entries.firstOrNull { it.name == saved } } ?: NoticePrivacy.PHONE

    /** The choice holds at once for the notices already on the screen, not only for the next ones. */
    fun set(context: Context, privacy: NoticePrivacy) {
        val before = privacy(context)
        prefs(context).edit().putString(PRIVACY, privacy.name).apply()
        if (before != privacy) NoticeRedress.privacy(context)
    }

    /** Pure: what was saved, or sound; "off" is never read for a notice that cannot be off. */
    fun read(saved: String?, kind: NoticeKind): NoticeSound =
        choices(kind).firstOrNull { it.name == saved } ?: NoticeSound.SOUND

    fun choices(kind: NoticeKind): List<NoticeSound> =
        NoticeSound.entries.filter { it != NoticeSound.OFF || kind.canBeOff }

    /** One tap: the next choice. */
    fun next(kind: NoticeKind, now: NoticeSound): NoticeSound =
        choices(kind).let { it[(it.indexOf(now) + 1) % it.size] }

    fun next(now: NoticePrivacy): NoticePrivacy =
        NoticePrivacy.entries.let { it[(now.ordinal + 1) % it.size] }
}
