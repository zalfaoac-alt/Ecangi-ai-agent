package org.ecangi.agent.iaaa.diag

import org.ecangi.agent.cleanv2.tr

/**
 * What he can do about a problem. Words only: nothing here changes a setting, a file or Eagle itself, and every advice
 * that needs a change in the code says that a person has to make it.
 */
internal object Advice {
    fun of(i: Incident): String = when (i.rule) {
        ServiceRules.RULE -> service(i)
        DatabaseCheck.RULE -> tr("احفظ نسخة احتياطية من الذاكرة الآن، ثم شارك هذا التقرير. لم يغيّر Eagle شيئاً في الملف.")
        Findings.ROOM_RULE, "store-size" -> tr("أفرغ بعض مساحة الهاتف من إعداداته.")
        "low-memory" -> tr("أغلق التطبيقات التي لا تستعملها قبل العمل على ملفات كبيرة.")
        "background-use" -> tr("راجع المهام الليلية والمتابعة التلقائية في الإعدادات، وأوقف ما لا تحتاجه.")
        "unknown-outcome-left" -> tr("افتح لوحة المهام وقل ما الذي حدث فعلاً في الخطوة المعلّقة.")
        "checks-stale" -> tr("اضغط «افحص الآن». إن تكرر ذلك، اسمح لـEagle بالعمل في الخلفية من إعدادات البطارية.")
        else -> tr("شارك التقرير مع من يصلح Eagle. لا يغيّر Eagle نفسه بنفسه.")
    }

    private fun service(i: Incident): String {
        val fault = Fault.entries.firstOrNull { "fault=${it.name}" == i.evidence.lastOrNull { e -> e.startsWith("fault=") } }
        return when (fault) {
            Fault.KEY_REFUSED -> tr("المفتاح أو تسجيل الدخول مرفوض. أدخله من جديد في الإعدادات.")
            Fault.NO_BALANCE -> tr("رصيد هذه الخدمة انتهى. اشحنه من موقعها أو اختر خدمة أخرى في الإعدادات.")
            Fault.LIMIT -> tr("بلغت حدّ الطلبات في هذه الخدمة. انتظر قليلاً أو اختر خدمة أخرى.")
            else -> tr("العطل عند الخدمة نفسها غالباً. انتظر قليلاً، ثم جرّب مرة أخرى.")
        }
    }
}
