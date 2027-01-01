package org.ecangi.agent.iaaa.notice

import android.app.NotificationManager
import org.ecangi.agent.cleanv2.tr

/** What a notice asks of him: a decision or an act, only to know, or the progress of running work. */
internal enum class NoticeLevel(val importance: Int) {
    ALERT(NotificationManager.IMPORTANCE_HIGH),
    INFO(NotificationManager.IMPORTANCE_DEFAULT),
    PROGRESS(NotificationManager.IMPORTANCE_LOW)
}

private const val HOUR = 3_600_000L
private const val DAY = 24 * HOUR

/**
 * Every notice Eagle can post, in one list (NTF-01, NTF-11). [asked] = he set it himself at that hour, so quiet hours
 * never silence it. [again] = how long the same notice with the same words stays said. [life] = after this it is old
 * news and Android takes it away (0 = it stays until he deals with it).
 */
internal enum class NoticeKind(
    val channel: String, val level: NoticeLevel, val asked: Boolean = false, val again: Long = Long.MAX_VALUE,
    val life: Long = 0
) {
    REMINDER("eagle_reminders", NoticeLevel.ALERT, asked = true),
    DAILY("eagle_daily_answers", NoticeLevel.INFO, asked = true, life = DAY),
    NEEDS_YOU("eagle_needs_you", NoticeLevel.ALERT, again = DAY),
    /** Which service works for him, and at whose cost: told once for each occasion. */
    SERVICE("eagle_service", NoticeLevel.ALERT),
    PROMISES("eagle_commitments", NoticeLevel.ALERT, again = HOUR),
    BACKUP("eagle-memory-backup", NoticeLevel.ALERT, again = HOUR),
    TASKS("eagle_long_tasks", NoticeLevel.INFO),
    /** Where running work has got to, every few minutes; an hour later it is old news. */
    WORK_NEWS("eagle_work_news", NoticeLevel.INFO, again = 0, life = HOUR),
    /** Something he asked Eagle to watch changed. */
    WATCH("eagle_watch", NoticeLevel.ALERT, again = 0),
    /** The day of a forecast has come: what happened, and whether Eagle was right. */
    FORECAST("eagle_forecast", NoticeLevel.INFO),
    PROMISES_BRIEF("eagle_commitments_brief", NoticeLevel.INFO, again = HOUR, life = DAY),
    MORNING("eagle_morning", NoticeLevel.INFO, life = 16 * HOUR),
    OVERNIGHT("eagle_overnight", NoticeLevel.INFO, life = DAY),
    PREDICTIVE("eagle-predictive", NoticeLevel.INFO, again = 0),
    RADAR("eagle-radar", NoticeLevel.INFO, again = 0),
    PROGRESS("ignacio_background_tasks", NoticeLevel.PROGRESS, again = 0);

    /** A reminder he asked for may be made silent, never switched off: cancelling it is the way to end it. */
    val canBeOff: Boolean get() = this != REMINDER

    val label: String get() = when (this) {
        REMINDER -> tr("التذكيرات")
        DAILY -> tr("أجوبة المهام اليومية")
        NEEDS_YOU -> tr("مهام تنتظر قرارك")
        SERVICE -> tr("الميزانية وخدمة الذكاء")
        PROMISES -> tr("الوعود المستحقة")
        BACKUP -> tr("تعطّل النسخ الاحتياطي")
        TASKS -> tr("نتائج المهام الطويلة")
        WORK_NEWS -> tr("أين وصل العمل الطويل")
        WATCH -> tr("تغيّر ما أراقبه لك")
        FORECAST -> tr("نتيجة توقّع")
        PROMISES_BRIEF -> tr("ملخص الوعود")
        MORNING -> tr("ملاحظة الصباح")
        OVERNIGHT -> tr("نتائج عمل الليل")
        PREDICTIVE -> tr("الذكاء الاستباقي")
        RADAR -> tr("رادار الفرص")
        PROGRESS -> tr("تقدّم المهام الخلفية")
    }
}
