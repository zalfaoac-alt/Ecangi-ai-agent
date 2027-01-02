package org.ecangi.agent.iaaa.brief

import android.content.Context
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.schedule.ScheduleStore
import org.ecangi.agent.iaaa.schedule.ScheduledWorker

/**
 * The daily brief and the weekly look at itself: two entries among his own daily tasks, so he sees them in his list and
 * moves, changes or stops them there like any other. They are put there once; one that he stopped never comes back.
 */
internal object Briefs {
    private const val PREFS = "eagle_proactive"
    private const val DAY = "brief_day"
    private const val WEEK = "brief_week"
    private const val MORNING = "08:00"
    private const val EVENING = "18:00"
    private const val SUNDAY = "7"

    fun day(): String = listOf(
        tr("موجز اليوم. انظر في تقويمي اليوم وغداً، ووعودي ومواعيدها، وتذكيراتي، ومشاريعي المفتوحة، وما تراقبه لي، وتوقعاتك القريبة، وجديد ما أتابعه."),
        tr("اكتب لي صفحة قصيرة تبدأ بالأهم: ما يحتاجني اليوم، وما تعارض أو توقف أو اقترب، وما تغيّر."),
        tr("إن كان هناك أمر واحد يستحق أن تسبقني إليه فحضّره كاملاً واعرضه، وإلا فلا تقترح شيئاً. لا تكرر ما قلته أمس إن لم يتغيّر.")).joinToString(" ")

    fun week(): String = listOf(
        tr("مراجعة الأسبوع لنفسك. افتح سجل عملك، وقل لي في صفحة قصيرة أين أخطأت ولماذا، وكم كانت توقعاتك دقيقة، وكم كلّفتني."),
        tr("وانظر هل ظهر نموذج جديد يستحق التجربة، واعرض عليّ أن تمتحنه قبل أي تبديل."),
        tr("ثم اقترح تحسيناً واحداً أوافق عليه أو أرفضه.")).joinToString(" ")

    /** Pure: what has still to be put in his list, as key to the entry's hour, days and words. */
    internal fun missing(put: Set<String>): Map<String, Triple<String, String, String>> =
        mapOf(DAY to Triple(MORNING, "", day()), WEEK to Triple(EVENING, SUNDAY, week())).filterKeys { it !in put }

    fun ensure(context: Context) = runCatching {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val store = ScheduledWorker.store(context)
        missing(listOf(DAY, WEEK).filterTo(HashSet()) { prefs.contains(it) }).forEach { (key, entry) ->
            val (time, days, words) = entry
            // It may be there without its mark: the phone went off in between, or his list came from a copy.
            val added = there(store.all(), words) ?: store.add(true, time, words, days)
            check(prefs.edit().putString(key, added.id).commit()) { "brief not marked" }
            ScheduledWorker.plan(context, added)
        }
    }

    internal fun there(all: List<ScheduleStore.Entry>, words: String): ScheduleStore.Entry? = all.firstOrNull {
        it.daily && it.text == words }

    /** The written brief says more than the short morning note, so only one of the two speaks. */
    fun speaks(context: Context): Boolean = runCatching {
        val id = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(DAY, null) ?: return false
        speaks(ScheduledWorker.store(context).get(id))
    }.getOrDefault(false)

    internal fun speaks(entry: ScheduleStore.Entry?): Boolean = entry?.runnable == true &&
        !entry.lastStatus.startsWith("failed") && !entry.lastStatus.startsWith("skipped")
}
