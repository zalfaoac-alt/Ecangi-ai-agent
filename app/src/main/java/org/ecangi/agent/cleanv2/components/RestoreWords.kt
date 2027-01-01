package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.tr

/**
 * What the memory says about a restore is written in English for whoever repairs Eagle. This says the same to him in his
 * language: what came back, what did not, and what he can do. Nothing is said better than it was.
 */
internal object RestoreWords {
    private val COUNTS = Regex("facts: (\\d+), conversations: (\\d+), projects: (\\d+)")

    /** A finished and verified restore. */
    fun done(report: String): String = listOfNotNull(
        tr("تمت الاستعادة، وتأكد إيجل من النتيجة."),
        COUNTS.find(report)?.destructured?.let { (facts, chats, projects) ->
            tr("المعلومات: %s، المحادثات: %s، المشاريع: %s.", facts, chats, projects)
        },
        if (OTHER_PART in report) tr("جزء من ذاكرتك على الهاتف لا يُفتح الآن، فبقي كما هو. حين يُفتح اختر ملف النسخة نفسه من جديد.") else null,
        if ("Not in this backup" in report) tr("ما ليس في هذه النسخة بقي على هاتفك كما كان.") else null
    ).joinToString("\n")

    /** Why it did not go through; an error without words of its own is said in general, never in English. */
    fun failed(message: String?): String {
        val text = message.orEmpty()
        return when {
            text.startsWith("This backup cannot be used") -> tr("لا يمكن استعمال هذه النسخة: كلمة السر خاطئة، أو الملف تالف أو ناقص.")
            text.startsWith("The device key was lost") -> tr("ضاع مفتاح الذاكرة على هذا الهاتف. ابدأ بالاسترجاع من صفحة حماية الذاكرة أولاً.")
            text.startsWith("The device key is unavailable") -> tr("مفتاح الذاكرة لا يُفتح الآن. افتح قفل الهاتف ثم أعد المحاولة.")
            text.startsWith("Restore did not complete") -> tr("لم يُحذف شيء مما عندك ولم يتكرر.")
            text.startsWith("Restore could not be verified") -> tr("لم يطابق ما كُتب ما في النسخة، فلم تُحسب الاستعادة تامة.")
            else -> tr("لم تُحسب الاستعادة تامة.")
        }
    }

    /** Why a record lies aside. */
    fun aside(reason: String): String = when (reason) {
        "old copy that differed from the vault" -> tr("نسخة قديمة تختلف عن الذاكرة الحالية")
        else -> tr("لم يمكن فتحه")
    }

    private const val OTHER_PART = "cannot be opened; it was left as it is"
}
