package org.ecangi.agent.iaaa.notice

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import org.ecangi.agent.cleanv2.tr

/** NTF-15: what stands between Eagle and him on this phone now, and what no app can promise. */
internal object DeliveryHealth {
    /** Where in the phone's settings a limit is lifted. */
    enum class Fix { NOTIFICATIONS, CHANNEL, SILENCE, ALARMS, BATTERY, APP }

    data class Facts(
        val allowed: Boolean = true, val closed: List<NoticeKind> = emptyList(), val silenced: Boolean = false,
        val exact: Boolean = true, val batterySaved: Boolean = false, val restricted: Boolean = false
    )

    data class Limit(val text: String, val fix: Fix, val channel: String = "")

    /** Pure: only what is true now, the gravest first. */
    fun limits(facts: Facts): List<Limit> = buildList {
        if (!facts.allowed) add(Limit(tr("إشعارات إيجل مقفلة في الهاتف: لن يظهر أي تذكير."), Fix.NOTIFICATIONS))
        else facts.closed.forEach {
            add(Limit(tr("«%s» مقفل في إعدادات الهاتف: لن يظهر.", it.label), Fix.CHANNEL, it.channel))
        }
        if (facts.restricted)
            add(Limit(tr("الهاتف يمنع إيجل من العمل في الخلفية: قد تتأخر التذكيرات أو لا تأتي."), Fix.APP))
        if (!facts.exact) add(Limit(tr("المنبّه الدقيق غير مسموح: قد يتأخر التذكير دقائق أو أكثر."), Fix.ALARMS))
        if (facts.silenced) add(Limit(tr("وضع عدم الإزعاج مفعّل الآن: تصل الإشعارات بلا صوت أو لا تظهر."), Fix.SILENCE))
        if (facts.batterySaved) add(Limit(tr("توفير البطارية قد يؤخّر عمل إيجل في الخلفية، مثل أجوبة المهام اليومية."),
            Fix.BATTERY))
    }

    /** What stays true on every Android phone, however it is set. */
    fun always(): List<String> = listOf(
        tr("«قبله الهاتف» لا يعني أنك رأيته: أندرويد لا يخبر أي تطبيق بذلك."),
        tr("إذا أوقفت إيجل إجبارياً من إعدادات الهاتف توقفت التذكيرات حتى تفتحه."),
        tr("بعد إعادة تشغيل الهاتف لا تأتي التذكيرات قبل أن تفتح قفله أول مرة، " +
            "ثم يأتي ما فات موعده متأخراً ويقول ذلك."),
        tr("بعض الشركات تضيف توفير بطارية خاصاً بها لا يستطيع إيجل رؤيته."))

    fun read(context: Context): Facts {
        val manager = context.getSystemService(NotificationManager::class.java)
        val alarms = context.getSystemService(AlarmManager::class.java)
        val power = context.getSystemService(PowerManager::class.java)
        val activity = context.getSystemService(ActivityManager::class.java)
        val refusals = NoticeKind.entries.associateWith { Notices.blocked(context, it) }
        return Facts(
            allowed = refusals.values.any { it == null || it.endsWith("CHANNEL_DISABLED") },
            closed = refusals.filterValues { it != null }.keys.toList(),
            silenced = manager != null &&
                manager.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL,
            exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms?.canScheduleExactAlarms() == true,
            batterySaved = power?.isIgnoringBatteryOptimizations(context.packageName) == false,
            restricted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && activity?.isBackgroundRestricted == true)
    }

    /** Opens the phone's own page for it; Eagle changes nothing there itself. */
    fun page(context: Context, limit: Limit): Intent {
        val app = Uri.parse("package:" + context.packageName)
        return when (limit.fix) {
            Fix.NOTIFICATIONS -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            Fix.CHANNEL -> Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, limit.channel)
            Fix.SILENCE -> Intent(Settings.ACTION_SOUND_SETTINGS)
            Fix.ALARMS -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, app)
                else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app)
            Fix.BATTERY -> Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            Fix.APP -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app)
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
