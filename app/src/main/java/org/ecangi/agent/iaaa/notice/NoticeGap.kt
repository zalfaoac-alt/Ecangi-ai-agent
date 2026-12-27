package org.ecangi.agent.iaaa.notice

import android.content.Context

/** NTF-13: when the record could not be written, that is remembered and shown, never passed over. */
internal object NoticeGap {
    private const val SINCE = "record_gap_since"
    private const val WEEK = 7 * 24 * 3_600_000L
    /** The gap began in this run of Eagle, so what is missing is still in memory and can be written. */
    @Volatile private var here = false

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(NoticeSettings.PREFS, Context.MODE_PRIVATE)

    /** Since when the record of notices is known to be incomplete; 0 = it is whole. */
    fun since(context: Context): Long = prefs(context).getLong(SINCE, 0)

    /** Passes [recorded] on. */
    fun note(context: Context, recorded: Boolean): Boolean {
        val saved = since(context)
        val next = next(saved, recorded, here, System.currentTimeMillis())
        if (!recorded && saved == 0L) here = true
        if (next == 0L) here = false
        if (next != saved) prefs(context).edit().putLong(SINCE, next).apply()
        return recorded
    }

    /**
     * Pure: since when something is missing. Written after all, the gap is closed; one that an earlier run of Eagle
     * left cannot be repaired, and is said for a week.
     */
    fun next(saved: Long, recorded: Boolean, here: Boolean, now: Long): Long = when {
        !recorded -> if (saved == 0L) now else saved
        saved != 0L && !here && (now < saved || now - saved < WEEK) -> saved
        else -> 0
    }
}
