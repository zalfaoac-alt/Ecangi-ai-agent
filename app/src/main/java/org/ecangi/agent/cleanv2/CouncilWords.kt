package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.council.CouncilCompare.Verdict

/** What the council's own codes mean for him. A code without words of its own is said in general, never shown. */
internal object CouncilWords {
    fun why(code: String): String = when {
        code == "EMPTY_QUESTION" -> tr("السؤال فارغ")
        code == "QUESTION_TOO_LONG" -> tr("السؤال أطول من المسموح")
        code == "TOO_MANY_CALLS" -> tr("بلغت الأسئلة حدّها لهذه الساعة")
        code == "MODULE_STOPPED" -> tr("أُوقف إيجل")
        code == "BRAKE_UNAVAILABLE" -> tr("تعذّر حفظ عدد الأسئلة على الهاتف")
        code == "BUDGET" -> tr("بلغت الميزانية التي حددتها")
        code == "NO_KEY" -> tr("لا مفتاح له في الإعدادات")
        code == "NETWORK" -> tr("تعذّر الاتصال به")
        code == "TIMEOUT" -> tr("لم يجب في الوقت المسموح")
        code == "EMPTY" -> tr("جاء جوابه فارغاً")
        code == "HTTP_402" -> tr("رصيده انتهى")
        code == "HTTP_401" || code == "HTTP_403" -> tr("رفض المفتاح")
        code == "HTTP_429" -> tr("بلغ حد الاستعمال، حاول لاحقاً")
        code.startsWith("HTTP_") -> tr("خدمته لا تعمل الآن")
        else -> tr("سبب غير معروف")
    }

    fun verdict(name: String): String = when (Verdict.entries.firstOrNull { it.name == name }) {
        Verdict.SINGLE_ANSWER -> tr("أجاب نموذج واحد فقط، فلا مقارنة")
        Verdict.NO_ANSWER, null -> tr("لم يجب أحد")
        Verdict.NUMBERS_DIFFER -> tr("الأرقام مختلفة")
        Verdict.UNITS_DIFFER -> tr("وحدات القياس مختلفة")
        Verdict.NO_DIFFERENCE_FOUND -> tr("لم أجد فرقاً في الأرقام")
        Verdict.NO_DIFFERENCE_IN_CUT_ANSWERS -> tr("لم أجد فرقاً في الأرقام، لكن بعض الأجوبة مقتطع")
    }

    /** What the comparison could not see; null for a limit he does not need. */
    fun limit(code: String): String? = when (code) {
        "AMBIGUOUS_SEPARATOR" -> tr("رقم تُقرأ فاصلته بمعنيين")
        "MORE_THAN_40_NUMBERS" -> tr("ما زاد على 40 رقماً")
        "COMPARED_ON_CUT_ANSWER" -> tr("الجزء المقتطع من الأجوبة")
        "WORD_NUMBERS_FRACTIONS_DATES_NOT_COMPARED" -> tr("الأرقام المكتوبة بالكلمات والكسور والتواريخ")
        "NUMBER_WITHOUT_ITS_UNIT_IN_ONE_ANSWER" -> tr("رقم ذُكر في جواب دون وحدته")
        else -> null
    }
}
