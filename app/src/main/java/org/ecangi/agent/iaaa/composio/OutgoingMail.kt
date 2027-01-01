package org.ecangi.agent.iaaa.composio

import java.util.Date
import javax.activation.CommandMap
import javax.activation.DataHandler
import javax.activation.MailcapCommandMap
import javax.mail.Message
import javax.mail.Part
import javax.mail.Session
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeBodyPart
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeMultipart
import javax.mail.util.ByteArrayDataSource

/** Builds exactly the approved mail: nothing is quoted, signed or added to the owner's words. */
internal object OutgoingMail {
    /** What a reply takes from the newest message of its conversation, so Gmail keeps them together. */
    class Origin(val messageId: String?, val references: String?, val subject: String?)

    fun build(session: Session, from: String, mail: DirectMailbox.Outgoing, origin: Origin?): MimeMessage {
        val message = MimeMessage(session)
        message.setFrom(InternetAddress(from))
        recipients(message, Message.RecipientType.TO, mail.people.to)
        recipients(message, Message.RecipientType.CC, mail.people.cc)
        recipients(message, Message.RecipientType.BCC, mail.people.bcc)
        message.setSubject(mail.subject ?: replySubject(origin?.subject), UTF_8)
        origin?.messageId?.let {
            message.setHeader("In-Reply-To", it)
            val earlier = origin.references?.trim()?.ifBlank { null }
            message.setHeader("References", listOfNotNull(earlier, it).joinToString(" "))
        }
        message.sentDate = Date()
        val file = mail.file
        if (file == null) message.setText(mail.body, UTF_8) else message.setContent(MimeMultipart(
            MimeBodyPart().apply { setText(mail.body, UTF_8) },
            MimeBodyPart().apply {
                dataHandler = DataHandler(ByteArrayDataSource(file.bytes, file.mime))
                fileName = javax.mail.internet.MimeUtility.encodeText(file.name, UTF_8, null)
                disposition = Part.ATTACHMENT
            }))
        message.saveChanges()
        return message
    }

    private fun recipients(message: MimeMessage, type: Message.RecipientType, list: List<String>) {
        if (list.isNotEmpty()) message.setRecipients(type, list.map { InternetAddress(it, true) }.toTypedArray())
    }

    fun replySubject(subject: String?): String {
        val original = subject.orEmpty().trim()
        return if (original.startsWith("re:", ignoreCase = true)) original else "Re: $original".trim()
    }

    /** Android does not load the library's own content table reliably, so it is stated here. */
    fun handlers() {
        val map = (CommandMap.getDefaultCommandMap() as? MailcapCommandMap) ?: MailcapCommandMap()
        listOf("text/plain" to "text_plain", "text/html" to "text_html", "multipart/*" to "multipart_mixed",
            "message/rfc822" to "message_rfc822").forEach { (type, handler) ->
            map.addMailcap("$type;; x-java-content-handler=com.sun.mail.handlers.$handler")
        }
        CommandMap.setDefaultCommandMap(map)
    }

    private const val UTF_8 = "UTF-8"
}
