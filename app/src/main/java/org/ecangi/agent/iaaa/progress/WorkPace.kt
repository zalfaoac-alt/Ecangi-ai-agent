package org.ecangi.agent.iaaa.progress

import android.content.Context
import org.ecangi.agent.iaaa.notice.NoticeSettings

/** How often he wants to hear where running work has got to. */
internal object WorkPace {
    private const val KEY = "work_news_minutes"
    private const val USUAL = 7
    val CHOICES = listOf(5, USUAL, 10)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(NoticeSettings.PREFS, Context.MODE_PRIVATE)

    fun minutes(context: Context): Int = read(prefs(context).getInt(KEY, USUAL))

    fun set(context: Context, minutes: Int) { prefs(context).edit().putInt(KEY, read(minutes)).apply() }

    fun read(saved: Int): Int = saved.takeIf { it in CHOICES } ?: USUAL

    fun next(now: Int): Int = CHOICES[(CHOICES.indexOf(now) + 1) % CHOICES.size]
}
