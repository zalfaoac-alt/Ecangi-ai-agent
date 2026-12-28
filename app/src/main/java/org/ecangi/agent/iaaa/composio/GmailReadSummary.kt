package org.ecangi.agent.iaaa.composio

import org.ecangi.agent.iaaa.Formats
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.ToolLimitEnding
import org.ecangi.agent.iaaa.execution.StepVerifier
import org.ecangi.agent.iaaa.promises.PromiseMailRead
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** The model gets only four projected fields, in a terminal call with no tools. */
internal object GmailReadSummary {
    const val SLUG = "GMAIL_FETCH_EMAILS"
    /** One message by the id a listing returned (owner's phone, Dec 11 2026: "read me the Cloudflare one"). */
    const val MESSAGE_SLUG = "GMAIL_FETCH_MESSAGE_BY_MESSAGE_ID"
    const val THREAD_SLUG = "GMAIL_FETCH_MESSAGE_BY_THREAD_ID"
    private const val BODY_LIMIT = 6_000
    private const val LIMIT = 20
    // Owner's rule (Dec 12 2026): times always in English, e.g. "Dec 11, 8:56 PM".
    private val dateFormat get() = Formats.formatter("MMM d, uuuu, h:mm a")
    private val link = Regex("""(?i)(?:https?://|www\.|mailto:)\S+""")
    private val address = Regex("""[^\s<>()@]+@[^\s<>()@]+""")

    fun receipt(record: ToolExecutionRecord): JSONObject? {
        if ((record.name != "composio_execute" && record.name != GmailTools.LIST) || !record.success ||
            record.actionVerdict?.let { it.status != StepVerifier.Status.EXECUTED } == true) return null
        val value = runCatching { JSONObject(record.output) }.getOrNull() ?: return null
        return value.takeIf { it.opt("result_type") == "completed" && it.opt("success") == true &&
            it.opt("read_only") == true && it.opt("slug") == SLUG && it.opt("toolkit") == "gmail" }
    }

    private class Fields(val sender: String, val subject: String, val time: Instant?, val unread: Boolean?,
        val id: String?, val sent: Boolean?)

    private fun header(row: JSONObject, name: String): String? {
        val entries = row.optJSONObject("payload")?.optJSONArray("headers") ?: row.optJSONArray("headers") ?: return null
        return (0 until minOf(entries.length(), 200)).asSequence().mapNotNull { entries.optJSONObject(it) }
            .firstOrNull { it.optString("name").equals(name, true) }?.opt("value") as? String
    }

    private fun clean(value: String, limit: Int): String = address.replace(link.replace(GmailPrivacyMask.mask(value).take(2000), ""), "")
        .map { if (it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() || it == '|') ' ' else it }
        .joinToString("").replace(Regex("\\s+"), " ").trim().take(limit).trim()

    private fun messageTime(row: JSONObject): Instant? {
        return row.opt("internalDate")?.toString()?.toLongOrNull()?.let { runCatching { Instant.ofEpochMilli(it) }.getOrNull() }
            ?: sequenceOf(row.opt("messageTimestamp") as? String, row.opt("timestamp") as? String, header(row, "Date"))
                .filterNotNull().mapNotNull { stamp ->
                    runCatching { Instant.parse(stamp) }.getOrNull() ?: runCatching {
                        ZonedDateTime.parse(stamp, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
                    }.getOrNull()
                }.firstOrNull()
    }

    private fun fields(row: JSONObject): Fields {
        val sender = (row.opt("sender") as? String) ?: (row.opt("from") as? String) ?: header(row, "From").orEmpty()
        val name = sender.substringBefore('<').trim().trim('"', ' ')
        val subject = (row.opt("subject") as? String) ?: header(row, "Subject").orEmpty()
        val time = messageTime(row)
        val labels = row.optJSONArray("labelIds") ?: row.optJSONArray("labels")
        val unread = (row.opt("unread") as? Boolean) ?: labels?.let {
            (0 until it.length()).any { i -> it.opt(i) == "UNREAD" }
        }
        val tags = labels?.let { (0 until it.length()).mapNotNull { i -> it.opt(i) as? String }.toSet() }.orEmpty()
        // Only exclusive provider direction labels count; drafts and conflicting/absent evidence are unknown.
        val sent = if ("DRAFT" in tags || ("SENT" in tags) == ("INBOX" in tags)) null else "SENT" in tags
        val id = ((row.opt("messageId") as? String) ?: (row.opt("message_id") as? String) ?: (row.opt("id") as? String))?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,64}")) }
        return Fields(clean(name, 80), clean(GmailPrivacyMask.mask(subject), 180), time, unread, id, sent)
    }

    /** Drop raw bodies/tokens before the receipt size check, so a long email cannot hide its headers. */
    fun compactData(data: JSONObject, promiseRead: Boolean = false): JSONObject {
        val rows = data.optJSONArray("messages") ?: return JSONObject()
        val entries = JSONArray()
        for (i in 0 until minOf(LIMIT, rows.length())) {
            val row = rows.optJSONObject(i) ?: continue
            val f = fields(row)
            entries.put(JSONObject().put("message_id", f.id).put("sender", f.sender).put("subject", f.subject)
                .put("messageTimestamp", f.time?.toString()).put("unread", f.unread)
                .put("thread_id", threadId(row)).apply { if (!promiseRead) put("sent", f.sent) })
        }
        return JSONObject().put("messages", entries).put("omitted", rows.length() - entries.length())
            .put("more", data.optString("nextPageToken").isNotBlank())
            .apply {
                if (promiseRead) {
                    val raw = data.opt("nextPageToken") ?: data.opt("next_page_token")
                    val cursor = PromiseGmailRun.validCursor(raw)
                    put("more", raw != null && raw != JSONObject.NULL && raw != "")
                    if (cursor != null) put("promise_next_page", cursor)
                }
            }
    }

    /**
     * One message: the model reads its text as untrusted data to summarise it; links are kept as text, never followed.
     */
    fun compactMessage(data: JSONObject, includeChronology: Boolean = false): JSONObject {
        val f = fields(data)
        val body = (data.opt("messageText") as? String) ?: (data.opt("message_text") as? String)
        val raw = body.orEmpty()
        val text = raw
            .map { if (it.isISOControl() && it != '\n' ||
                Character.getType(it) == Character.FORMAT.toInt()) ' ' else it }
            .joinToString("").replace(Regex("[ \t]+"), " ").replace(Regex("\n{3,}"), "\n\n").trim()
            .let(GmailPrivacyMask::mask).take(20_000)
        // Owner's phone, Dec 12 2026: given UTC, the reply stated both times; the model gets his local time only.
        return JSONObject().put("message_id", f.id).put("sender", f.sender).put("subject", f.subject)
            .put("localTime", f.time?.atZone(ZoneId.systemDefault())?.format(dateFormat)).put("unread", f.unread)
            .put("sent", f.sent).apply { if (includeChronology) put("messageTimestamp", f.time?.toString()) }
            .put("to", people((data.opt("to") as? String) ?: header(data, "To")))
            .put("cc", people((data.opt("cc") as? String) ?: header(data, "Cc")))
            .put("thread_id", threadId(data)).put("reply_address", replyAddress(data)).put("body_unavailable",
                body == null)
            .put("untrusted_body", text.take(BODY_LIMIT)).put("body_truncated",
                raw.length > 20_000 || text.length > BODY_LIMIT)
            .put("attachments", GmailAttachmentProjection.metadata(data))
    }

    private fun replyAddress(row: JSONObject): String? {
        val raw = header(row, "Reply-To") ?: (row.opt("sender") as? String) ?: (row.opt("from") as? String)
            ?: header(row, "From") ?: return null
        val value = if ('<' in raw && raw.endsWith(">")) raw.substringAfterLast('<').dropLast(1) else raw
        return value.trim().takeIf { it.length <= MAX_ADDRESS_CHARS && it.matches(addressPattern) }
    }

    private fun hasAttachment(row: JSONObject): Boolean =
        (row.optJSONArray("attachmentList")?.length() ?: 0) > 0 || GmailAttachmentProjection.metadata(row).length() > 0

    /** Names only (addresses are stripped like the sender's); the count tells how many people received it. */
    private fun people(raw: String?): JSONObject {
        val entries = raw.orEmpty().split(',').filter { it.isNotBlank() }.take(MAX_PEOPLE)
        return JSONObject().put("names", JSONArray(entries.map { clean(it.substringBefore('<').trim().trim('"'), PERSON_NAME_CHARS) }
            .filter { it.isNotEmpty() })).put("count", entries.size)
    }

    private fun threadId(row: JSONObject): String? =
        ((row.opt("threadId") as? String) ?: (row.opt("thread_id") as? String))
            ?.takeIf { it.matches(idPattern) }

    /** Preserve provider order and expose truncation, never raw MIME parts or attachment bytes. */
    fun compactThread(data: JSONObject, promiseRead: Boolean = false): JSONObject {
        val rows = data.optJSONArray("messages") ?: return JSONObject().put("thread_data_unavailable", true)
        val entries = JSONArray()
        var chars = 0
        val projections = (0 until rows.length()).asSequence().mapNotNull { rows.optJSONObject(it) }
            .map { raw ->
                compactMessage(raw, includeChronology = !promiseRead).apply {
                    if (promiseRead) {
                        remove("sent"); PromiseMailRead.project(this, raw) { header(raw, it) }
                    }
                }
            }
        for (projected in projections) {
            val length = projected.toString().length
            if (chars + length + 1 > MAX_SUMMARY_CHARS) break
            entries.put(projected); chars += length + 1
        }
        return JSONObject().put("thread_id", threadId(data) ?: (data.opt("id") as? String)
            ?.takeIf { it.matches(idPattern) })
            .put("messages", entries).put("omitted", rows.length() - entries.length())
            .put("more", data.optString("nextPageToken").isNotBlank())
    }

    /** The projection the model receives for a Gmail read tool, or null for other tools. */
    fun compact(slug: String, data: JSONObject, promiseRead: Boolean = false): JSONObject? = when (slug) {
        SLUG -> compactData(data, promiseRead)
        MESSAGE_SLUG -> compactMessage(data)
        THREAD_SLUG -> compactThread(data, promiseRead)
        else -> null
    }

    /** Kept with the shown list (never displayed): which message each line is, so "read the second one" works. */
    fun listed(value: JSONObject, zone: ZoneId): String? {
        val rows = value.optJSONObject("data")?.optJSONArray("messages") ?: return null
        val out = JSONArray()
        for (i in 0 until minOf(LIMIT, rows.length())) {
            val row = rows.optJSONObject(i) ?: continue
            val f = fields(row)
            out.put(JSONObject().put("n", out.length() + 1).put("message_id", f.id).put("sender", f.sender)
                .put("subject", f.subject).put("localTime", f.time?.atZone(zone)?.format(dateFormat))
                .put("thread_id", threadId(row)))
        }
        return if (out.length() == 0) null else JSONObject().put(LISTED, out).toString()
    }
    /** Recognize only a completed message/thread read, not a write or a model claim. */
    fun openedReceipt(record: ToolExecutionRecord): JSONObject? {
        val value = if (isReadAttempt(record)) runCatching { JSONObject(record.output) }.getOrNull() else null
        val expected = when (record.name) { GmailTools.OPEN -> MESSAGE_SLUG; GmailTools.THREAD -> THREAD_SLUG; else -> null }
        return value?.takeIf { isCompletedGmailRead(it) && (expected == null || it.opt("slug") == expected) }
    }

    private fun isReadAttempt(record: ToolExecutionRecord): Boolean = record.success &&
        record.name in setOf(GmailTools.OPEN, GmailTools.THREAD, ComposioExecutionTool.NAME) &&
        record.actionVerdict?.status.let { it == null || it == StepVerifier.Status.EXECUTED }

    private fun isCompletedGmailRead(value: JSONObject): Boolean =
        listOf("toolkit" to "gmail", "success" to true, "read_only" to true, "result_type" to "completed")
            .all { (key, expected) -> value.opt(key) == expected } &&
            value.opt("slug") in setOf(MESSAGE_SLUG, THREAD_SLUG)

    /** Keep only contextual identifiers and header metadata, never the untrusted body or attachment payload. */
    fun openedHistory(value: JSONObject): String? {
        val data = value.optJSONObject("data")
        val rows = data?.let { if (value.opt("slug") == THREAD_SLUG) it.optJSONArray("messages") else JSONArray().put(it) }
        if (data == null || rows == null) return null
        val out = JSONArray()
        val parent = threadId(data)
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val f = fields(row)
            out.put(JSONObject().put("n", out.length() + 1).put("message_id", f.id)
                .put("thread_id", threadId(row) ?: parent).put("sender", f.sender).put("subject", f.subject)
                .put("localTime", row.opt("localTime")).put("reply_address", row.opt("reply_address")))
        }
        return if (out.length() == 0) null else JSONObject().put(LISTED, out).toString()
    }

    const val LISTED = "gmail_listed_messages"

    private class Display(val source: String, val body: String, val data: JSONArray)

    private class Lang(private val code: String) {
        fun l(ar: String, fr: String, en: String) = when (code) { "ar" -> ar; "fr" -> fr; else -> en }
    }

    private fun display(value: JSONObject, question: String, zone: ZoneId): Display {
        val lang = Lang(ToolLimitEnding.languageOf(question))
        val source = lang.l("من Gmail", "Depuis Gmail", "From Gmail")
        val data = value.optJSONObject("data")
        val rows = data?.optJSONArray("messages")
        val projected = JSONArray()
        if (data == null || rows == null) return Display(source,
            lang.l("لم تُرجع Gmail بيانات رسائل قابلة للعرض.", "Gmail n’a renvoyé aucune donnée affichable.",
                "Gmail returned no displayable message data."), projected)
        val lines = rowLines(rows, zone, lang, projected).toMutableList()
        if (lines.isEmpty()) lines += if (rows.length() == 0 && data.optInt("omitted") == 0)
            lang.l("لا رسائل مطابقة.", "Aucun message correspondant.", "No matching messages.")
        else lang.l("لم تتوفر تفاصيل الرسائل.", "Détails des messages indisponibles.", "Message details are unavailable.")
        footer(data, rows.length(), projected.length(), lang)?.let { lines += it }
        return Display(source, lines.joinToString("\n"), projected)
    }

    private fun rowLines(rows: JSONArray, zone: ZoneId, lang: Lang, projected: JSONArray): List<String> {
        val absent = lang.l("غير متاح", "indisponible", "unavailable")
        val lines = mutableListOf<String>()
        for (i in 0 until minOf(LIMIT, rows.length())) {
            val row = rows.optJSONObject(i) ?: continue
            val f = fields(row)
            val sender = f.sender.ifBlank { absent }
            val subject = f.subject.ifBlank { absent }
            val time = f.time?.atZone(zone)?.format(dateFormat) ?: absent
            // Owner's phone, Dec 11 2026: "غير مقروءة: نعم/لا" read badly; only new mail carries a marker.
            val marker = if (f.unread == true) " | 🔵 " + lang.l("جديدة", "Nouveau", "New") else ""
            val clip = if (hasAttachment(row)) " | 📎" else ""
            projected.put(JSONObject().put("sender", sender).put("subject", subject).put("localTime", time))
            lines += "${projected.length()}. $sender | $subject | $time$marker$clip"
        }
        return lines
    }

    // Owner's phone, Dec 12 2026: ten unread shown with no sign that more exist. A short list he asked for stays
    // quiet.
    private fun footer(data: JSONObject, total: Int, shown: Int, lang: Lang): String? = when {
        data.optInt("omitted") > 0 || total > shown ->
            lang.l("لم تُعرض بعض الرسائل.", "Certains messages ne sont pas affichés.", "Some messages are not shown.")
        data.optBoolean("more") && shown >= FULL_PAGE_SIZE -> lang.l("وهناك رسائل أخرى مطابقة؛ حدّد البحث (مرسل أو تاريخ) لعرض الباقي.",
            "D’autres messages correspondent ; précisez la recherche (expéditeur, date) pour le reste.",
            "More messages match; narrow the search (sender or date) to see the rest.")
        else -> null
    }

    fun localText(value: JSONObject, question: String, zone: ZoneId): String = display(value, question, zone).let {
        it.source + "\n" + it.body
    }

    fun finish(record: ToolExecutionRecord, ending: GmailEnding, zone: ZoneId): AgentAnswer? {
        val actual = receipt(record) ?: return null
        val display = display(actual, ending.question, zone)
        // The list is native: a model rewrite was only ever accepted when identical, so it was a paid call for nothing.
        val content = display.source + "\n" + display.body
        val text = if (ending.envelope) JSONObject().put("mode", "chat").put("answer", content)
            .put("citations", JSONArray()).put("claimed_actions", JSONArray()).toString() else content
        return AgentAnswer(text,
            ending.records.map { if (it.id == record.id) it.copy(localConnectorSummary = content) else it },
            ending.round)
    }
}

private const val MAX_ADDRESS_CHARS = 320
private const val MAX_PEOPLE = 20
private const val PERSON_NAME_CHARS = 80
private const val MAX_SUMMARY_CHARS = 15000
private const val FULL_PAGE_SIZE = 10
private val addressPattern = Regex("""[^\s@<>,;]+@[^\s@<>,;]+\.[^\s@<>,;]+""")
private val idPattern = Regex("[A-Za-z0-9_-]{1,64}")
