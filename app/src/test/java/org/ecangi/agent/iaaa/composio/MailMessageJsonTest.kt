package org.ecangi.agent.iaaa.composio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Properties
import javax.mail.Session
import javax.mail.internet.MimeMessage

class MailMessageJsonTest {
    private val ids = MailMessageJson.Ids("18c0000000000001", "18c0000000000000", listOf("\\Inbox", "Work"), true)
    private fun mail(raw: String) = MimeMessage(Session.getInstance(Properties()),
        raw.trimIndent().replace("\n", "\r\n").byteInputStream(Charsets.UTF_8))

    @Before fun handlers() = OutgoingMail.handlers()

    private val mixed = """
        From: =?UTF-8?B?2LPZhNmF2Yk=?= <salma@x.com>
        To: owner@gmail.com
        Subject: =?UTF-8?B?2YXYsdit2KjYpw==?=
        Date: Mon, 21 Dec 2026 10:00:00 +0200
        List-Unsubscribe: <https://x.com/u>
        MIME-Version: 1.0
        Content-Type: multipart/mixed; boundary=B

        --B
        Content-Type: multipart/alternative; boundary=C

        --C
        Content-Type: text/plain; charset=UTF-8

        نص الرسالة
        --C
        Content-Type: text/html; charset=UTF-8

        <p>web</p>
        --C--
        --B
        Content-Type: application/pdf; name=a.pdf
        Content-Disposition: attachment; filename=a.pdf
        Content-Transfer-Encoding: base64

        AQID
        --B--
        """

    @Test fun aFullMessagePassesThroughTheExistingReader() {
        val data = MailMessageJson.full(mail(mixed), ids)
        val read = GmailReadSummary.compactMessage(data)
        assertEquals("سلمى", read.getString("sender"))
        assertEquals("مرحبا", read.getString("subject"))
        assertEquals("نص الرسالة", read.getString("untrusted_body"))
        assertEquals("salma@x.com", read.getString("reply_address"))
        assertEquals("a.pdf", read.getJSONArray("attachments").getJSONObject(0).getString("filename"))
        assertEquals(false, read.get("sent"))
        assertTrue(data.toString().contains("List-Unsubscribe"))
        assertFalse(data.toString().contains("AQID"))   // the file itself is not downloaded
    }

    @Test fun theAttachmentIsFoundAgainByItsPath() {
        val message = mail(mixed)
        val request = GmailAttachmentRequest("read", ids.message, "a.pdf")
        val part = request.select(MailMessageJson.full(message, ids))
        var bytes = ByteArray(0)
        MailMessageJson.walk(message) { p, path ->
            if (path == part.attachmentId) bytes = p.inputStream.use { MailMessageJson.bytes(it, 10).first }
        }
        assertArrayEquals(byteArrayOf(1, 2, 3), bytes)
    }

    @Test fun aWebOnlyMessageKeepsItsLines() {
        val text = MailMessageJson.text(mail("""
            Subject: x
            MIME-Version: 1.0
            Content-Type: text/html; charset=UTF-8

            <style>p{}</style><p>One</p><p>Two<br>Three</p><script>bad()</script>
            """))
        assertEquals("One\nTwo\nThree", text)
    }

    @Test fun systemLabelsAreWrittenLikeTheGmailApi() =
        assertEquals(listOf("INBOX", "Work", "UNREAD"), MailMessageJson.labels(ids))

    @Test fun aLongStreamIsCutAndReported() {
        assertEquals(3 to false, MailMessageJson.bytes(ByteArray(5).inputStream(), 3).let { it.first.size to it.second })
        assertEquals(5 to true, MailMessageJson.bytes(ByteArray(5).inputStream(), 5).let { it.first.size to it.second })
    }

    @Test fun aListRowNeedsOnlyTheEnvelope() {
        val row = GmailReadSummary.compactData(org.json.JSONObject().put("messages",
            org.json.JSONArray().put(MailMessageJson.row(mail(mixed), ids)))).getJSONArray("messages").getJSONObject(0)
        assertEquals("سلمى", row.getString("sender"))
        assertEquals("18c0000000000000", row.getString("thread_id"))
    }
}
