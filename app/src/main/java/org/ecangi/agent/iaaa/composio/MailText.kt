package org.ecangi.agent.iaaa.composio

import org.jsoup.Jsoup
import java.io.InputStream
import java.nio.charset.Charset
import javax.mail.Part
import javax.mail.internet.ContentType
import javax.mail.internet.MimeUtility

/** The readable text of one mail, whatever its form, and bounded reading of its parts. */
internal object MailText {
    private const val MAX_TEXT_BYTES = 400_000
    private const val BUFFER = 8192

    /** The plain text when there is one, otherwise the text of the web version; null when the mail has neither. */
    fun of(mail: Part): String? {
        var plain: String? = null
        var html: String? = null
        MailMessageJson.walk(mail) { part, _ ->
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
}
