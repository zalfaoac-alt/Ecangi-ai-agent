package org.ecangi.agent.iaaa.provider

import android.content.Context
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.UiWords
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.notice.Notice
import org.ecangi.agent.iaaa.notice.NoticeKind
import org.ecangi.agent.iaaa.notice.Notices
import org.ecangi.agent.iaaa.spend.SpendMeter
import java.time.LocalDate

/**
 * Owner's rule of 31 December 2026: he sets a budget and Eagle works inside it without coming back to him. At its end,
 * or while he has set none, he is told first and a free service then goes on by itself if it can; if none can, Eagle
 * waits and tells him. No change of service is silent.
 */
internal interface ServiceTold {
    /** Said before a free service is asked in the place of his paid one. False: his phone did not show it to him. */
    fun moving(cause: Throwable): Boolean

    /** Nothing goes on: what he is told now. The same failure comes back, with what he can do. */
    fun stopped(cause: Throwable, freeAsked: Boolean): Throwable

    /** A free service could go on, but he could not be told first: the work waits, and says why where it stands. */
    fun untold(cause: Throwable): Throwable = cause

    /** Another service of his answered where the answer itself cannot say so. */
    fun answered(name: String)

    /** The reason, for the line above an answer. */
    fun why(cause: Throwable, language: String): String

    companion object {
        private const val MONTH = 7
        private const val MOVED = "service-moved"
        private const val STOPPED = "service-stopped"

        /** Pure: why his paid service does not go on. [limit] null: he set no budget. */
        fun reason(cause: Throwable, name: String, limit: String?,
                   language: String = java.util.Locale.getDefault().language): String {
            val (text, values) = parts(cause, name, limit)
            return UiWords.fill(UiWords.translate(text, language), values)
        }

        private fun parts(cause: Throwable, name: String, limit: String?): Pair<String, List<String>> = when {
            cause is SpendMeter.BudgetReached && limit == null -> "لم تحدّد ميزانية لـ %s، فلا يُستخدم." to listOf(name)
            cause is SpendMeter.BudgetReached ->
                "انتهت ميزانية %s التي حددتها (%s)، أو لم يبقَ منها ما يكفي." to listOf(name, limit.orEmpty())
            "HTTP 402" in cause.message.orEmpty() -> "نفد رصيدك عند %s." to listOf(name)
            cause is org.ecangi.agent.iaaa.DeepSeekKeyMissing ||
                Regex("HTTP (401|403)\\b").containsMatchIn(cause.message.orEmpty()) ->
                "مفتاح %s ناقص أو مرفوض." to listOf(name)
            else -> "%s لا يجيب الآن." to listOf(name)
        }

        /** Pure: what he can do about it. */
        fun remedy(cause: Throwable, name: String): String = when {
            cause is SpendMeter.BudgetReached ->
                tr("لاستخدام %s، حدّد ميزانيته أو ارفعها من الإعدادات ← مفاتيح API ← الإنفاق.", name)
            "HTTP 402" in cause.message.orEmpty() -> tr("لاستخدام %s، اشحن رصيدك عنده.", name)
            else -> ""
        }

        fun of(context: Context): ServiceTold = Phone(context.applicationContext)
    }

    private class Phone(private val app: Context) : ServiceTold {
        override fun moving(cause: Throwable): Boolean = post(MOVED, cause, tr("إيجل ينتقل إلى خدمة مجانية"),
            tr("أكمل على خدمة مجانية ما يمكن إكماله، وأخبرك إن تعذّر ذلك."))

        override fun stopped(cause: Throwable, freeAsked: Boolean): Throwable {
            if (cause !is SpendMeter.BudgetReached) return cause
            val now = if (freeAsked) tr("ولم تستطع أي خدمة مجانية إكمال هذا الطلب الآن، فتوقفت. القرار لك.")
                else tr("هذا العمل يحتاج إلى الخدمة المدفوعة، فتوقف. القرار لك.")
            post(STOPPED, cause, tr("إيجل توقف وينتظر قرارك"), now)
            return SpendMeter.BudgetReached(cause.provider, cause.text + "\n" + now)
        }

        override fun untold(cause: Throwable): Throwable = if (cause !is SpendMeter.BudgetReached) cause
            else SpendMeter.BudgetReached(cause.provider, cause.text + "\n" + tr("توجد خدمة مجانية جاهزة، " +
                "لكن إشعارات إيجل مغلقة فلم أستطع إخبارك أولاً، فتوقفت. افتح الإشعارات أو حدّد الميزانية."))

        override fun answered(name: String) {
            Notices.post(app, Notice(NoticeKind.SERVICE, "service-other", tr("أجابت خدمة أخرى"),
                tr("تعذّر الجواب على خدمتك الأساسية، فأجابت %s بدلاً منها.", name),
                occasion = LocalDate.now().toString()))
        }

        override fun why(cause: Throwable, language: String): String =
            reason(cause, name(cause), limit(cause), language)

        /** Once a month for one limit, once a day for a failure: told, not repeated with every question. */
        private fun post(key: String, cause: Throwable, title: String, next: String): Boolean {
            val budget = cause is SpendMeter.BudgetReached
            val day = LocalDate.now().toString()
            val body = listOf(reason(cause, name(cause), limit(cause)), next, remedy(cause, name(cause)))
                .filter { it.isNotEmpty() }.joinToString("\n")
            return Notices.post(app, Notice(NoticeKind.SERVICE, "$key:${account(cause)}", title, body,
                occasion = if (budget) day.take(MONTH) else day)).delivered
        }

        private fun account(cause: Throwable): String =
            if (cause is SpendMeter.BudgetReached) SpendMeter.account(cause.provider)
            else if (BackupMind.main(app) != null) SpendMeter.BACKUP else SpendMeter.DEEPSEEK

        private fun name(cause: Throwable): String = when (account(cause)) {
            SpendMeter.DEEPSEEK -> "DeepSeek"
            SpendMeter.GEMINI -> "Gemini"
            else -> BackupMind.of(app)?.model?.name ?: app.getString(R.string.independence_backup)
        }

        private fun limit(cause: Throwable): String? =
            SpendMeter.Store(app).status(account(cause)).budget?.let(SpendMeter::usd)
    }
}
