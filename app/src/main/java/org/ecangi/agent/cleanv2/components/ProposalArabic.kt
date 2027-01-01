package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.selfimprove.ImprovementProposals

/** The card speaks the language chosen in Eagle. The work order copied for the builder stays English. */
internal object ProposalArabic {
    data class Card(val title: String, val problem: String, val suggestion: String, val risk: String)

    fun of(p: ImprovementProposals.Proposal): Card {
        val kind = p.id.substringBefore(':')
        val key = p.id.substringAfter(':', "")
        val n = p.count
        return when (kind) {
            "TOOL_FAILURE" -> Card(tr("أداة تفشل باستمرار: %s", key), tr("فشل استدعاء الأداة '%s' %s مرات خلال آخر 14 يوماً.", key, n),
                if (key == "screen_tap") tr("راجع سبب الفشل المسجّل لأداة الهاتف وهل تغيّرت الشاشة. فرّق بين الرفض الأمني والفشل، " +
                    "واقرأ الشاشة الحالية قبل اقتراح فعل آخر، ولا تكرر نقرة مجهولة النتيجة تلقائياً.")
                else tr("اعرف السبب من الأمثلة (موقع محجوب أو تنسيق أو انتهاء مهلة) ثم عالجه ببديل أو رسالة أوضح أو بتجاوز هذا المصدر."),
                tr("منخفض: محصور في معالجة أخطاء هذه الأداة."))
            "PROVIDER_ERROR" -> Card(tr("أخطاء خدمة الذكاء الاصطناعي: %s", key), tr("ردّت الخدمة بـ'%s' %s مرات خلال آخر 14 يوماً.", key, n),
                tr("افحص الحساب (الرصيد والمفتاح والحدود) وإعادة المحاولة أو البديل لهذا الخطأ."), tr("منخفض إلى متوسط: يؤثر في " +
                    "إعادة محاولة الطلبات."))
            "LOW_VERIFICATION" -> Card(tr("إجابات ضعيفة المصادر"),
                tr("%s إجابات دُعمت بأقل من 60% من المقاطع التي يحصيها فاحص المصادر الآلي. هذا ليس مقياساً لدقة الإجابات عموماً.", n),
                tr("راجع هذه الأسئلة في الامتحان: أضفها كسيناريوهات ثم حسّن قواعد البحث أو الاستشهاد."),
                tr("متوسط: مطالبات البحث وقواعد التحقق مشتركة بين كل الإجابات."))
            "REVISION_DISCARDED" -> Card(tr("المراجعات جعلت الإجابات أسوأ"), tr("أنتجت جولة المراجعة إجابة أسوأ %s مرات فأُهملت.", n),
                tr("اجعل تعليمات المراجعة أدق لهذه الحالات."), tr("متوسط: يؤثر في كل إجابة تُراجَع."))
            else -> Card(p.title, p.problem, p.suggestion, p.risk)
        }
    }
}
