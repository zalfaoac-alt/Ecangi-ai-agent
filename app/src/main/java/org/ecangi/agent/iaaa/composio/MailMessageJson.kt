package org.ecangi.agent.iaaa.composio

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.InputStream
import java.nio.charset.Charset
import javax.mail.Message
import javax.mail.Multipart
import javax.mail.Part
import javax.mail.internet.ContentType
import javax.mail.internet.MimeUtility

/** Turns a mail-server message into the Gmail-shaped data the existing readers accept. No attachment is downloaded. */
internal object MailMessageJson {
    private const val MAX_TEXT_BYTES = 400_000
    private const val MAX_PARTS = 500
    private const val BASE64_LINE = 78.0
    private const val BASE64_LINE_BYTES = 57
    private const val BUFFER = 8192
    private val ENVELOPE = listOf("From", "To", "Cc", "Reply-To", "Date", "Subject")
    private val DETAIL = ENVELOPE + listOf("Auto-Submitted", "Precedence", "List-Unsubscribe")

    class Ids(val message: String, val thread: String, val labels: List<String>, val unread: Boolean)

    fun row(mail: Message, ids: Ids): JSONObject = base(mail, ids, envelope(mail))

    fun full(mail: Message, ids: Ids): JSONObject {
        val headers = JSONArray()
        DETAIL.forEach { name -> mail.getHeader(name)?.forEach { headers.put(header(name, decoded(it))) } }
        val files = JSONArray()
        walk(mail) { part, path -> if (part.fileName != null) files.put(file(part, path)) }
        return base(mail, ids, headers).put("messageText", text(mail)).apply {
            getJSONObject("payload").put("parts", files)
        }
    }

    /** Listing uses only the envelope the server already returned, so it costs one round trip. */
    private fun envelope(mail: Message): JSONArray = JSONArray().apply {
        mail.from?.firstOrNull()?.let { put(header("From", shown(it))) }
        mail.subject?.let { put(header("Subject", decoded(it))) }
    }

    private fun shown(address: javax.mail.Address): String =
        (address as? javax.mail.internet.InternetAddress)?.toUnicodeString() ?: address.toString()

    private fun base(mail: Message, ids: Ids, headers: JSONArray): JSONObject = JSONObject()
        .put("messageId", ids.message).put("threadId", ids.thread)
        .put("internalDate", (mail.receivedDate ?: mail.sentDate)?.time?.toString())
        .put("labelIds", JSONArray(labels(ids))).put("payload", JSONObject().put("headers", headers))

    /** Pure: the mail server writes system labels as "\Inbox"; the Gmail API writes "INBOX". */
    fun labels(ids: Ids): List<String> = ids.labels.map {
        if (it.startsWith("\\")) it.drop(1).uppercase(java.util.Locale.ROOT) else it
    } + (if (ids.unread) listOf("UNREAD") else emptyList())

    private fun header(name: String, value: String) = JSONObject().put("name", name).put("value", value)

    private fun decoded(raw: String): String =
        runCatching { MimeUtility.decodeText(MimeUtility.unfold(raw)) }.getOrDefault(raw)

    private fun file(part: Part, path: String): JSONObject = JSONObject().put("filename", decoded(part.fileName))
        .put("mimeType", part.contentType.substringBefore(';').trim().lowercase(java.util.Locale.ROOT))
        .put("body", JSONObject().put("size", size(part)).put("attachmentId", path))

    /** The server counts encoded characters; a base64 line of 78 characters carries 57 bytes. */
    private fun size(part: Part): Int {
        val encoded = part.size.coerceAtLeast(0)
        val base64 = part.getHeader("Content-Transfer-Encoding")?.firstOrNull()?.trim().equals("base64", true)
        return if (base64) (encoded / BASE64_LINE * BASE64_LINE_BYTES).toInt() else encoded
    }

    /** The plain text when there is one, otherwise the text of the web version; null when the mail has neither. */
    fun text(mail: Part): String? {
        var plain: String? = null
        var html: String? = null
        walk(mail) { part, _ ->
            if (part.fileName == null && !part.disposition.equals(Part.ATTACHMENT, true)) {
                if (plain == null && part.isMimeType("text/plain")) plain = read(part)
                if (plain == null && html == null && part.isMimeType("text/html")) html = read(part)
            }
        }
        return plain?.takeIf { it.isNotBlank() } ?: html?.let(::webText) ?: plain
    }

    private fun webText(html: String): String {
        val page = Jsoup.parse(html)
        page.select("script,style,head").remove()
        page.select("br").append("\\n")
        page.select("p,div,tr,li,h1,h2,h3").prepend("\\n")
        return page.text().replace("\\n", "\n").replace(Regex(" *\n *"), "\n").replace(Regex("\n{3,}"), "\n\n").trim()
    }

    private fun read(part: Part): String {
        val named = runCatching { ContentType(part.contentType).getParameter("charset") }.getOrNull()
        val charset = runCatching { Charset.forName(MimeUtility.javaCharset(named)) }.getOrDefault(Charsets.UTF_8)
        return String(part.inputStream.use { bytes(it, MAX_TEXT_BYTES).first }, charset)
    }

    /** At most [limit] bytes, and whether the stream ended there. */
    fun bytes(input: InputStream, limit: Int): Pair<ByteArray, Boolean> {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER)
        var read = input.read(buffer, 0, minOf(BUFFER, limit))
        while (read > 0) {
            out.write(buffer, 0, read)
            read = input.read(buffer, 0, minOf(BUFFER, limit - out.size()).coerceAtLeast(0))
        }
        return out.toByteArray() to (input.read() < 0)
    }

    /** Every leaf part in document order, each with a stable path such as "p-0-2". */
    fun walk(root: Part, visit: (Part, String) -> Unit) {
        val pending = ArrayDeque<Pair<Part, String>>().apply { add(root to "p") }
        var seen = 0
        while (pending.isNotEmpty() && seen++ < MAX_PARTS) {
            val (part, path) = pending.removeFirst()
            val children = if (part.isMimeType("multipart/*")) part.content as? Multipart else null
            if (children == null) visit(part, path)
            else for (i in children.count - 1 downTo 0) pending.addFirst(children.getBodyPart(i) to "$path-$i")
        }
    }
}
