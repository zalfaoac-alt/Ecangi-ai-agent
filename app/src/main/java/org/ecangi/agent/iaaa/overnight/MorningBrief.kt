package org.ecangi.agent.iaaa.overnight

import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.Formats
import org.ecangi.agent.iaaa.QuietHours
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.spend.SpendMeter
import java.time.Instant
import java.time.ZoneId

/**
 * The one-page morning brief: what the night did, task by task, in plain words. Pure. Findings shown are only the
 * verified sentences the task store kept (each quoted from a source that was read); nothing is summarised by a model
 * here, so the brief cannot claim more than was proven.
 *
 * Cost is an estimate, never presented as a bill: the meter prices DeepSeek's reported token counts at DeepSeek's
 * published rates. It covers every Eagle use of DeepSeek during the night, not only this work, and does not include
 * web search or another model provider. When any reply had no price data it is shown as unknown, never $0.
 */
object MorningBrief {
    private const val TITLE_CHARS = 70
    private const val FINDING_CHARS = 160
    /** Pure: the owner's name for the night's mind: DeepSeek, or the address and model he chose. */
    private fun mind(provider: String) = if (provider == SpendMeter.DEEPSEEK) "DeepSeek"
        else provider.substringAfter(':').substringBefore('#')

    private fun scope(provider: String) = "(" + (
        if (provider == SpendMeter.DEEPSEEK) tr("تقدير من عدد الكلمات بأسعار DeepSeek المنشورة")
        else tr("تقدير من عدد الكلمات بالأسعار التي أدخلتها")) + ". " +
        tr("يشمل كل استعمال إيجل لخدمة %s أثناء الليل، ولا يشمل بحث الويب والخدمات الأخرى", mind(provider)) + ")"

    private val TIME get() = Formats.formatter("h:mm a")

    fun build(last: OvernightStore.Last, task: (String) -> BackgroundTaskStore.Task?, zone: ZoneId): String {
        val cost = last.spendMicros?.let { SpendMeter.usd(it) + " " + scope(last.provider) }
            ?: tr("غير معروفة (لا تتوفر بيانات الكلفة)")
        val head = listOf(
            tr("ما فعله إيجل في الليل: من %s إلى %s", time(last.startedAt, zone), time(last.endedAt, zone)),
            tr("سبب التوقف: %s", reasonText(last.reason, last.provider)),
            tr("الخطوات المنفّذة: %s. كلفة %s: %s", last.steps, mind(last.provider), cost),
        )
        val items = last.ids.mapIndexed { index, id -> "${index + 1}. " + item(task(id)) }
        return (head + items).joinToString("\n")
    }

    /** Pure: the owner-facing words for a reason code; one without words is said in general, never as a code. */
    fun reasonText(code: String, provider: String = SpendMeter.DEEPSEEK): String = when (code) {
        OvernightRunner.ALL_DONE -> tr("لم يبقَ عمل ممكن هذه الليلة.")
        OvernightRunner.NOTHING_RUNNABLE -> tr("تعذّر بدء العمل الباقي.")
        OvernightPolicy.WINDOW_CLOSED -> tr("انتهى وقت عمل الليل عند %s.", Formats.hour(OvernightPolicy.END_HOUR))
        OvernightPolicy.STEP_LIMIT -> tr("بلغ حد الأمان، وهو %s خطوة في الليلة.", OvernightPolicy.MAX_STEPS_PER_NIGHT)
        OvernightPolicy.BUDGET -> tr("ميزانية %s غير محددة أو بلغت حدها، ولم تكن خدمة مجانية جاهزة.", mind(provider))
        OvernightPolicy.STOPPED -> tr("أنت ضغطت «إيقاف».")
        OvernightPolicy.MODULE_OFF -> tr("أُطفئ عمل الليل.")
        OvernightPolicy.BATTERY_LOW -> tr("كانت البطارية منخفضة.")
        OvernightPolicy.BEFORE_WINDOW -> tr("لم يحن وقت عمل الليل بعد.")
        OvernightPolicy.PEAK_PRICE -> tr("كان ينتظر وقت السعر الأرخص.")
        else -> tr("توقف لسبب لم يُعرف.")
    }

    private fun item(task: BackgroundTaskStore.Task?): String {
        if (task == null) return tr("حُذفت المهمة، فلا تفاصيل عنها.")
        val title = task.steps.firstOrNull()?.instruction.orEmpty().take(TITLE_CHARS)
        val done = task.steps.count { it.state == BackgroundTaskStore.StepState.COMPLETED }
        val found = tr("نتائج مثبتة بمصدر: %s.", task.steps.sumOf { it.citations.size })
        val dropped = task.steps.sumOf { it.discarded }
        val status = when (task.state) {
            BackgroundTaskStore.State.COMPLETED -> tr("اكتملت: %s.", title) + " " + found +
                if (dropped > 0) " " + tr("حُذف ما لا يدعمه مصدر: %s.", dropped) else ""
            BackgroundTaskStore.State.PAUSED -> tr("توقفت: %s.", title) + " " +
                tr("لم تنجح الخطوة %s من %s.", done + 1, task.steps.size) + " " +
                (if (OvernightAuthorization.needsReauthorization(task.errorCode)) tr("تحتاج إلى موافقتك من جديد.")
                else tr("لم تُعَد المحاولة.")) + " " + found
            BackgroundTaskStore.State.CANCELLED -> tr("أُلغيت: %s.", title)
            else -> tr("لم تكتمل: %s.", title) + " " + tr("أُنجز %s من %s، ويُكمَل الليلة القادمة.", done, task.steps.size)
        }
        val first = task.steps.flatMap { it.citations }.firstOrNull()?.text?.take(FINDING_CHARS)
        return if (first == null) status else "$status\n   - $first"
    }

    private fun time(millis: Long, zone: ZoneId): String = TIME.format(Instant.ofEpochMilli(millis).atZone(zone))
}
