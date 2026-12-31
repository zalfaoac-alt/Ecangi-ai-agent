package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.Formats
import org.ecangi.agent.iaaa.overnight.OvernightReauthorization
import org.ecangi.agent.cleanv2.latin
import org.ecangi.agent.cleanv2.words
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Any action in plain lines, whatever the tool: built from the action's own data, so a new tool never shows raw code.
 * Every value stays visible; only the punctuation of the code, field names and date formats are turned into words.
 */
internal object ApprovalWords {
    private const val INDENT = "  "
    private val DAY get() = Formats.formatter("d/M/uuuu")
    private val MOMENT get() = Formats.formatter("d/M/uuuu, h:mm a")

    /** Null when the text is not an action's data; it is then shown exactly as it is. */
    fun lines(text: String, arabic: Boolean, unseen: Set<String> = emptySet()): String? {
        val data = try {
            JSONObject(text)
        } catch (_: JSONException) {
            return null
        }
        return ordered(data).filterNot { it in unseen }
            .joinToString("\n") { entry(name(it, arabic), seenValue(it, data.get(it)), arabic, "") }
            .ifBlank { words(arabic, "لا تفاصيل إضافية.") }
    }

    /** Who and what come first, then the decision, then the rest; the same order every time. */
    private fun ordered(data: JSONObject): List<String> = data.keys().asSequence().toList()
        .sortedWith(compareBy({ FIRST.indexOf(it).takeIf { at -> at >= 0 } ?: FIRST.size }, { it }))

    private fun entry(label: String, value: Any, arabic: Boolean, pad: String): String = when (value) {
        is JSONObject -> "$pad$label:\n" + ordered(value)
            .joinToString("\n") { entry(name(it, arabic), seenValue(it, value.get(it)), arabic, pad + INDENT) }
        is JSONArray -> "$pad$label:\n" + (0 until value.length())
            .joinToString("\n") { item(value.get(it), arabic, pad + INDENT) }
        else -> "$pad$label: " + within(plain(value, arabic), pad)
    }

    private fun item(value: Any, arabic: Boolean, pad: String): String = when (value) {
        is JSONObject -> "$pad• " + ordered(value)
            .joinToString("\n") { entry(name(it, arabic), seenValue(it, value.get(it)), arabic, pad + INDENT) }.trim()
        is JSONArray -> "$pad• " + (0 until value.length()).joinToString("، ".takeIf { arabic } ?: ", ") {
            within(plain(value.get(it), arabic), pad)
        }
        else -> "$pad• " + within(plain(value, arabic), pad)
    }

    /** A value may hold several lines: each is marked as his to read inside this value, never as a line of the card. */
    private fun within(text: String, pad: String) =
        text.replace(TURNS, "").split(BREAKS).joinToString("\n$pad$INDENT│ ")

    private fun plain(value: Any, arabic: Boolean): String = when (value) {
        true -> words(arabic, "نعم")
        false -> words(arabic, "لا")
        JSONObject.NULL -> "—"
        is String -> moment(value) ?: DECISIONS[value]?.let { inWords(it, arabic) } ?: value
        else -> value.toString()
    }

    /** "2026-12-27T09:00" reads as "27/12/2026, 9:00 AM"; anything else is left as written. */
    fun moment(value: String): String? = try {
        when (value.length) {
            DATE_LENGTH -> LocalDate.parse(value).format(DAY)
            in DATE_LENGTH + 1..LONGEST_MOMENT -> LocalDateTime.parse(value).format(MOMENT)
            else -> null
        }
    } catch (_: DateTimeException) {
        null
    }

    private fun inWords(pair: Pair<String, String>, arabic: Boolean): String =
        if (arabic) pair.first else latin(pair.first, pair.second)

    private fun name(key: String, arabic: Boolean): String =
        FIELDS[key]?.let { inWords(it, arabic) } ?: key.replace(TURNS, "").replace(BREAKS, " ").replace('_', ' ')

    private val FIRST = listOf("person", "title", "name", "to", "subject", "date", "when", "action", "text", "body")
    /** Marks that turn the direction of what follows, and marks nobody sees. */
    private val TURNS = Regex("[\\u202A-\\u202E" +
        "\\u2066-\\u2069\\u200B\\u2060\\uFEFF\\u0000-\\u0008\\u000E-\\u001F\\u007F]")
    private val BREAKS = Regex("\\r\\n|[\\n\\r\\u000B\\u000C\\u0085\\u2028\\u2029]")
    /** What Eagle's own night card also holds for the program: the same amounts in the smallest unit. */
    internal val NIGHT_UNSEEN = setOf("monthly_budget_usd_micros", "metered_month_usd_micros")
    private const val DATE_LENGTH = 10
    private const val LONGEST_MOMENT = 19

    internal val DECISIONS = mapOf(
        "CONFIRM" to ("تأكيد" to "confirm"), "DONE" to ("أُنجز" to "done"), "PARTIAL" to ("أُنجز جزئياً" to "partly done"),
        "CANCELLED" to ("أُلغي" to "cancelled"), "DISPUTED" to ("موضع خلاف" to "disputed"),
        "NOT_A_COMMITMENT" to ("ليس وعداً" to "not a commitment"), "NEW_DATE" to ("موعد جديد" to "new date"),
        "SNOOZE" to ("تأجيل التنبيه" to "snooze"), "ACCEPT_SUGGESTION" to ("قبول الاقتراح" to "accept the suggestion"),
        "REJECT_SUGGESTION" to ("رفض الاقتراح" to "reject the suggestion"), "REOPEN" to ("إعادة فتح" to "reopen"),
        "IMPORTANT" to ("مهم" to "important"), "NOT_IMPORTANT" to ("غير مهم" to "not important"),
        "WRONG_SIDE" to ("الطرف الآخر هو الملتزم" to "the other side must act"),
        "inbound" to ("رسالة وصلتك" to "received"), "outbound" to ("رسالة منك" to "sent by you"),
        OvernightReauthorization.NO_BUDGET to
            ("لم تحدّد ميزانية، فالخدمات المجانية وحدها" to "no budget set: free services only")
    )

    internal val FIELDS = mapOf(
        "title" to ("العنوان" to "Title"), "text" to ("النص" to "Text"), "content" to ("المحتوى" to "Content"),
        "name" to ("الاسم" to "Name"), "to" to ("إلى" to "To"), "from" to ("من" to "From"),
        "subject" to ("الموضوع" to "Subject"), "body" to ("نص الرسالة" to "Message"), "cc" to ("نسخة إلى" to "Cc"),
        "bcc" to ("نسخة مخفية إلى" to "Bcc"), "date" to ("التاريخ" to "Date"), "time" to ("الوقت" to "Time"),
        "when" to ("الموعد" to "When"), "at" to ("الموعد" to "At"), "start" to ("البدء" to "Starts"),
        "end" to ("الانتهاء" to "Ends"), "due" to ("تاريخ الاستحقاق" to "Due"), "days" to ("الأيام" to "Days"),
        "minutes" to ("الدقائق" to "Minutes"), "hour" to ("الساعة" to "Hour"), "minute" to ("الدقيقة" to "Minute"),
        "repeat" to ("التكرار" to "Repeat"), "action" to ("القرار" to "Decision"), "id" to ("الرمز الداخلي" to "Internal code"),
        "person" to ("الشخص" to "Person"), "number" to ("الرقم" to "Number"), "app" to ("التطبيق" to "App"),
        "location" to ("المكان" to "Place"), "file" to ("الملف" to "File"), "filename" to ("اسم الملف" to "File name"),
        "files" to ("الملفات" to "Files"), "photos" to ("الصور" to "Photos"), "album" to ("الألبوم" to "Album"),
        "goal" to ("الهدف" to "Goal"), "steps" to ("الخطوات" to "Steps"), "task" to ("المهمة" to "Task"),
        "question" to ("السؤال" to "Question"), "query" to ("عبارة البحث" to "Search words"), "url" to ("الرابط" to "Link"),
        "reason" to ("السبب" to "Reason"), "note" to ("ملاحظة" to "Note"), "key" to ("البند" to "Item"),
        "value" to ("القيمة" to "Value"), "lesson" to ("القاعدة" to "Rule"), "scope" to ("يسري على" to "Applies to"),
        "priority" to ("الأولوية" to "Priority"), "budget" to ("الميزانية" to "Budget"), "count" to ("العدد" to "Count"),
        "label" to ("الوصف" to "Label"), "description" to ("الوصف" to "Description"),
        "excerpts" to ("الرسائل" to "Messages"), "direction" to ("الاتجاه" to "Direction"),
        "timestamp" to ("الوقت" to "Time"), "delivery" to ("حالة الإرسال" to "Delivery"),
        "bodyTruncated" to ("النص مختصر" to "Text shortened"), "partial" to ("جزء من المحادثة فقط" to "Only part of the chat"),
        "preference" to ("كيف تريد الرد" to "How you want the reply"), "project" to ("المشروع" to "Project"),
        "entry" to ("ما يُكتب فيه" to "What is written in it"), "provider" to ("الخدمة" to "Service"),
        "resume_task_id" to ("المهمة التي تُستأنف" to "Task to go on with"),
        "monthly_budget_usd" to ("حدك الشهري بالدولار" to "Your monthly limit in dollars"),
        "metered_month_usd_estimate" to ("المصروف هذا الشهر بالدولار، تقديراً" to "Spent this month in dollars, estimated"),
        "step_number" to ("رقم الخطوة" to "Step number"), "part_number" to ("رقم الجزء" to "Part number"),
        "total_parts" to ("عدد الأجزاء" to "Number of parts"), "step_text" to ("نص الخطوة" to "Step text")
    )
}
