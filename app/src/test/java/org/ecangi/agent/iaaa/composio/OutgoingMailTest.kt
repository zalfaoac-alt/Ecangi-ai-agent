package org.ecangi.agent.iaaa.composio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Properties
import javax.mail.Message
import javax.mail.Session
import javax.mail.internet.AddressException
import javax.mail.internet.MimeMessage

class OutgoingMailTest {
    private val session = Session.getInstance(Properties())
    private fun mail(to: String = "a@x.com", subject: String? = "موضوع", file: DirectMailbox.File? = null) =
        DirectMailbox.Outgoing(DirectMailbox.People(listOf(to), listOf("c@x.com"), listOf("d@x.com")),
            subject, "سطر أول\nسطر ثانٍ", null, file)
    private fun wire(message: MimeMessage) = MimeMessage(session,
        ByteArrayOutputStream().apply { message.writeTo(this) }.toByteArray().inputStream())

    @Before fun handlers() = OutgoingMail.handlers()

    @Test fun arabicTextSubjectAndRecipientsSurviveTheWire() {
        val read = wire(OutgoingMail.build(session, "owner@gmail.com", mail(), null))
        assertEquals("موضوع", read.subject)
        assertEquals("سطر أول\nسطر ثانٍ", (read.content as String).replace("\r\n", "\n").trim())
        assertEquals("a@x.com", read.getRecipients(Message.RecipientType.TO).single().toString())
        assertEquals(3, read.allRecipients.size)
        assertNull(read.getHeader("In-Reply-To"))
    }

    @Test fun aReplyStaysInItsConversation() {
        val origin = OutgoingMail.Origin("<2@x>", "<1@x>", "Plan")
        val read = wire(OutgoingMail.build(session, "owner@gmail.com", mail(subject = null), origin))
        assertEquals("Re: Plan", read.subject)
        assertEquals("<2@x>", read.getHeader("In-Reply-To").single())
        assertEquals("<1@x> <2@x>", read.getHeader("References").single())
        assertEquals("RE: Plan", OutgoingMail.replySubject("RE: Plan"))
    }

    @Test fun theFileArrivesWhole() {
        val file = DirectMailbox.File("تقرير.pdf", "application/pdf", ByteArray(300) { it.toByte() })
        val read = wire(OutgoingMail.build(session, "owner@gmail.com", mail(file = file), null))
        val names = mutableListOf<String>()
        var bytes = ByteArray(0)
        MailMessageJson.walk(read) { part, _ -> if (part.fileName != null) {
            names += javax.mail.internet.MimeUtility.decodeText(part.fileName); bytes = part.inputStream.readBytes()
        } }
        assertEquals(listOf("تقرير.pdf"), names)
        assertArrayEquals(file.bytes, bytes)
        assertEquals("سطر أول\nسطر ثانٍ", MailText.of(read).orEmpty().replace("\r\n", "\n").trim())
    }

    @Test fun aWrongAddressIsRefusedBeforeAnythingIsSent() {
        assertThrows(AddressException::class.java) {
            OutgoingMail.build(session, "owner@gmail.com", mail(to = "a b@x"), null)
        }
    }
}
