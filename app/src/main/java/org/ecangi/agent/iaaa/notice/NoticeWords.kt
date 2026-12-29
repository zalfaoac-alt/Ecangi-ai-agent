package org.ecangi.agent.iaaa.notice

import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.diag.Stamp
import org.ecangi.agent.iaaa.schedule.DailyCatchUp
import org.ecangi.agent.iaaa.schedule.DailyWork
import org.ecangi.agent.iaaa.schedule.ReminderDelivery

/** Outcomes and refusals in his words, never the code's names, and never more than is known (NTF-15). */
internal object NoticeWords {
    fun reason(code: String): String = when (code) {
        "POST_NOTIFICATIONS_DENIED", "NOTIFICATIONS_DISABLED" -> tr("إشعارات إيجل مقفلة في إعدادات الهاتف")
        "REMINDER_CHANNEL_DISABLED", "CHANNEL_DISABLED" -> tr("هذا النوع مقفل في إعدادات الهاتف")
        "NOTIFICATION_STATUS_UNAVAILABLE" -> tr("تعذّر التحقق من حالة الإشعار")
        "NOTIFICATION_SERVICE_UNAVAILABLE" -> tr("خدمة الإشعارات في الهاتف لم تستجب")
        Notices.OWNER_OFF -> tr("أوقفت هذا النوع في إيجل")
        Notices.EXPIRED -> tr("مضى وقته")
        DailyCatchUp.LOST -> tr("كان الهاتف مطفأً أو إيجل موقوفاً في موعدها")
        ReminderDelivery.SUBJECT_DONE -> tr("انتهى موضوعه قبل موعده")
        DailyWork.SKIPPED_STOPPED -> tr("كان إيجل موقوفاً بأمرك")
        else -> tr("رفض الهاتف عرضه")
    }

    fun state(row: NoticeLedger.Row): String = when (row.state) {
        NoticeState.POSTED -> if (row.reason == Notices.PRESENTED) tr("قبله الهاتف، ولا يعرف إيجل إن رأيته")
            else tr("طلب إيجل عرض الإشعار؛ لم يتأكد ظهوره")
        NoticeState.BLOCKED -> tr("لم يظهر: %s", reason(row.reason))
        NoticeState.OFF -> tr("لم يُرسل: %s", reason(Notices.OWNER_OFF))
        NoticeState.OPENED -> tr("فتحته")
        NoticeState.DISMISSED -> tr("أزحته")
        NoticeState.WITHDRAWN -> if (row.reason.isEmpty()) tr("سُحب لأن موضوعه انتهى أو تغيّر")
            else tr("سُحب: %s", reason(row.reason))
    }

    /** The record is not whole, and he is told so instead of being shown it as complete. */
    fun gap(since: Long): String? = if (since == 0L) null
        else tr("السجل ناقص منذ %s: تعذّر حفظ إشعار أو أكثر، فقد يتكرر أو لا يعود بعد إعادة التشغيل.",
            Stamp.full(since))

    fun sound(sound: NoticeSound): String = when (sound) {
        NoticeSound.SOUND -> tr("بصوت")
        NoticeSound.SILENT -> tr("بلا صوت")
        NoticeSound.OFF -> tr("موقوف")
    }

    fun privacy(privacy: NoticePrivacy): String = when (privacy) {
        NoticePrivacy.PHONE -> tr("النص ظاهر، ويُخفى على شاشة القفل حسب إعداد هاتفك")
        NoticePrivacy.WORDLESS -> tr("بلا نص في أي إشعار، تقرأه داخل إيجل")
        NoticePrivacy.UNSEEN -> tr("لا يظهر شيء على شاشة القفل")
    }
}
