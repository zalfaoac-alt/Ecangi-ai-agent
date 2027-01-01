package org.ecangi.agent.iaaa.composio

import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.util.Properties
import javax.mail.Session
import javax.mail.internet.MimeMessage

class MailTextTest {
    private fun mail(raw: String) = MimeMessage(Session.getInstance(Properties()),
        raw.trimIndent().replace("\n", "\r\n").byteInputStream(Charsets.UTF_8))

    @Before fun handlers() = OutgoingMail.handlers()

    @Test fun aWebOnlyMessageKeepsItsLines() {
        val text = MailText.of(mail("""
            Subject: x
            MIME-Version: 1.0
            Content-Type: text/html; charset=UTF-8

            <style>p{}</style><p>One</p><p>Two<br>Three</p><script>bad()</script>
            """))
        assertEquals("One\nTwo\nThree", text)
    }

    @Test fun aLongStreamIsCutAndReported() {
        assertEquals(3 to false, MailText.bytes(ByteArray(5).inputStream(), 3).let { it.first.size to it.second })
        assertEquals(5 to true, MailText.bytes(ByteArray(5).inputStream(), 5).let { it.first.size to it.second })
    }
}
