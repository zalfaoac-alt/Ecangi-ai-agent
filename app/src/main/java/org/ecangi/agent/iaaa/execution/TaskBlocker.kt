package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.execution.TaskMachine.State

/**
 * What outside the task holds a step up, told apart so that he hears what it is and whether it needs him. Codes and
 * status numbers decide; [his] ones are not tried again until he goes on with the task himself.
 */
internal enum class TaskBlocker(val his: Boolean) {
    /** A connected account's sign-in ended or was withdrawn. */ ACCOUNT(true),
    /** A service refuses the key it was given. */ KEY(true),
    /** The balance of a service, or his own spending limit, is used up. */ CREDIT(true),
    /** The part of Eagle that has this tool is switched off. */ MODULE_OFF(true),
    /** Android's screen control is off. */ SCREEN_CONTROL(false),
    STORAGE(false),
    BATTERY(false),
    NETWORK(false),
    /** The page asks for a sign-in or refuses visitors like Eagle. */ SITE(false),
    /** The service answers with errors, too slowly, or asks to slow down. */ SERVICE(false);

    fun words(): String = when (this) {
        ACCOUNT -> tr("انتهى ربط الحساب المطلوب. جدّده من «حساباتي».")
        KEY -> tr("الخدمة ترفض مفتاحها. تحقّق من المفتاح في الإعدادات.")
        CREDIT -> tr("نفد رصيد الخدمة أو بلغت حدّ الصرف الذي وضعته.")
        MODULE_OFF -> tr("الأداة المطلوبة مطفأة في «الوحدات».")
        SCREEN_CONTROL -> tr("التحكم بالشاشة مطفأ في إعدادات الهاتف.")
        STORAGE -> tr("ذاكرة الهاتف ممتلئة.")
        BATTERY -> tr("وضع توفير البطارية يمنع التنفيذ الآن.")
        NETWORK -> tr("لا يوجد اتصال بالإنترنت.")
        SITE -> tr("الموقع يطلب تسجيل دخول أو يرفض القراءة.")
        SERVICE -> tr("الخدمة لا تستجيب الآن.")
    }

    companion object {
        private val ACCOUNT_ENDED = Regex("^(?:CONNECTION_EXPIRED|CONNECTION_REVOKED|NO_ACCOUNT)\\b")
        private val NO_CREDIT = Regex("^(?:TOOL_FAILED:)?(?:BUDGET_REACHED|BudgetReached|INSUFFICIENT_BALANCE)\\b|\\bHTTP 402\\b")
        private val OFF = Regex("^(?:UNKNOWN_TOOL|MODULE_DISABLED)\\b")
        private val REFUSED = Regex("\\bHTTP (?:401|403)\\b")
        private val NO_SCREEN = Regex("(?i)SERVICE_OFF|accessibility service is off")
        private val FULL = Regex("(?i)storage full|ENOSPC|No space left")
        private val BATTERY_SAVER = Regex("(?i)battery saver|BATTERY_SAVER")

        /** null = nothing outside the task is known to be the reason. */
        fun of(tool: String, output: String): TaskBlocker? = RetryPolicy.failureSignal(output).let { signal ->
            when {
                OFF.containsMatchIn(signal) -> MODULE_OFF
                ACCOUNT_ENDED.containsMatchIn(signal) -> ACCOUNT
                NO_CREDIT.containsMatchIn(signal) -> CREDIT
                // A page that refuses is the site's choice; anything else that refuses was given a key.
                REFUSED.containsMatchIn(signal) -> if (tool == "read_web_page") SITE else KEY
                NO_SCREEN.containsMatchIn(signal) -> SCREEN_CONTROL
                FULL.containsMatchIn(signal) -> STORAGE
                BATTERY_SAVER.containsMatchIn(signal) -> BATTERY
                else -> when (RetryPolicy.classify(output)) {
                    RetryPolicy.Kind.RESOURCE -> NETWORK
                    RetryPolicy.Kind.TRANSIENT -> SERVICE
                    else -> null
                }
            }
        }

        /** What holds the task up now, from its own record: nothing for one he paused himself. */
        fun of(task: ExecutionStore.Task): TaskBlocker? {
            val step = when (task.state) {
                State.WAITING_FOR_RESOURCE, State.PAUSED -> task.current
                State.FAILED -> task.steps.firstOrNull { it.state == ExecutionStore.StepState.FAILED }
                else -> null
            } ?: return null
            return of(step.tool, step.output)?.takeIf { step.output.isNotBlank() && (task.state != State.PAUSED || it.his) }
        }
    }
}
