package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.selfimprove.ImprovementProposals

/** The owner reads Arabic: the card shows these texts. The work order copied for the builder stays English. */
internal object ProposalArabic {
    data class Card(val title: String, val problem: String, val suggestion: String, val risk: String)

    fun of(p: ImprovementProposals.Proposal): Card {
        val kind = p.id.substringBefore(':')
        val key = p.id.substringAfter(':', "")
        val n = p.count
        return when (kind) {
            "TOOL_FAILURE" -> Card("أداة تفشل باستمرار: $key", "فشل استدعاء الأداة '$key' $n مرات خلال آخر 14 يوماً.",
                if (key == "screen_tap") "راجع سبب الفشل المسجّل لأداة الهاتف وهل تغيّرت الشاشة. فرّق بين الرفض " +
                    "الأمني والفشل، " +
                    "واقرأ الشاشة الحالية قبل اقتراح فعل آخر، ولا تكرر نقرة مجهولة النتيجة تلقائياً."
                else "اعرف السبب من الأمثلة (موقع محجوب أو تنسيق أو انتهاء مهلة) ثم عالجه ببديل أو رسالة أوضح أو " +
                    "بتجاوز هذا المصدر.",
                "منخفض: محصور في معالجة أخطاء هذه الأداة.")
            "PROVIDER_ERROR" -> Card("أخطاء خدمة الذكاء الاصطناعي: $key", "ردّت الخدمة بـ'$key' $n مرات خلال آخر " +
                "14 يوماً.",
                "افحص الحساب (الرصيد والمفتاح والحدود) وإعادة المحاولة أو البديل لهذا الخطأ.", "منخفض إلى متوسط: " +
                    "يؤثر في إعادة محاولة الطلبات.")
            "LOW_VERIFICATION" -> Card("إجابات ضعيفة المصادر",
                "$n إجابات دُعمت بأقل من 60% من المقاطع التي يحصيها فاحص المصادر الآلي. هذا ليس مقياساً لدقة " +
                    "الإجابات عموماً.",
                "راجع هذه الأسئلة في الامتحان: أضفها كسيناريوهات ثم حسّن قواعد البحث أو الاستشهاد.",
                "متوسط: مطالبات البحث وقواعد التحقق مشتركة بين كل الإجابات.")
            "REVISION_DISCARDED" -> Card("المراجعات جعلت الإجابات أسوأ", "أنتجت جولة المراجعة إجابة أسوأ $n مرات " +
                "فأُهملت.",
                "اجعل تعليمات المراجعة أدق لهذه الحالات.", "متوسط: يؤثر في كل إجابة تُراجَع.")
            else -> Card(p.title, p.problem, p.suggestion, p.risk)
        }
    }
}
