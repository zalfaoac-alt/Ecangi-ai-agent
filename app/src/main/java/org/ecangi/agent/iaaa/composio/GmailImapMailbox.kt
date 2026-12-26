package org.ecangi.agent.iaaa.composio

import com.sun.mail.gimap.GmailRawSearchTerm
import com.sun.mail.smtp.SMTPSSLTransport
import com.sun.mail.smtp.SMTPSendFailedException
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Properties
import javax.mail.AuthenticationFailedException
import javax.mail.Message
import javax.mail.MessagingException
import javax.mail.Part
import javax.mail.SendFailedException
import javax.mail.Session
import javax.mail.URLName

/**
 * Gmail over its own mail servers, with the maintained JavaMail library and its Gmail extension. The mailbox is always
 * opened read-only, so reading a message in Eagle never marks it read. Both connections are encrypted and verified.
 */
internal class GmailImapMailbox(private val account: DirectGmailAccount, visits: GmailFolders? = null) : DirectMailbox {
    private val session: Session = Session.getInstance(properties())
    private val folders = visits ?: GmailFolders(session, account)

    init { OutgoingMail.handlers() }

    override fun check() = folders.open { }

    override fun list(query: String?, max: Int, cursor: String?): DirectMailbox.Page = folders.open { folder ->
        val before = cursor?.let(::uidOf)
        val found = if (query == null) null else folder.search(GmailRawSearchTerm(query)).toList()
        val limit = if (before == null) folder.messageCount + 1 else folder.getMessageByUID(before)?.messageNumber
            ?: throw ComposioFailure(ComposioError.PROVIDER)
        val numbers = (found?.map { it.messageNumber } ?: (maxOf(1, limit - max - 1) until limit).toList())
            .filter { it < limit }.sortedDescending()
        val page = numbers.take(max).map(folder::getMessage)
        GmailFolders.fetch(folder, page)
        val rows = JSONArray()
        page.forEach { rows.put(MailMessageJson.row(it, GmailFolders.ids(it))) }
        DirectMailbox.Page(rows, page.lastOrNull()?.takeIf { numbers.size > max }?.let { CURSOR + folder.getUID(it) })
    }

    override fun message(id: String): JSONObject = folders.open { folder ->
        GmailFolders.one(folder, id).let { MailMessageJson.full(it, GmailFolders.ids(it)) }
    }

    override fun thread(id: String): DirectMailbox.Page = folders.open { folder ->
        val mails = GmailFolders.conversation(folder, id)
        val rows = JSONArray()
        // The newest messages matter most when a very long conversation is cut.
        mails.takeLast(MAX_THREAD).forEach { rows.put(MailMessageJson.full(it, GmailFolders.ids(it))) }
        DirectMailbox.Page(rows, "earlier".takeIf { mails.size > MAX_THREAD })
    }

    override fun attachment(messageId: String, partId: String, limit: Int): ByteArray = folders.open { folder ->
        var part: Part? = null
        MailMessageJson.walk(GmailFolders.one(folder, messageId)) { candidate, path ->
            if (path == partId) part = candidate
        }
        val (bytes, complete) = (part ?: attachmentFail("ATTACHMENT_NOT_FOUND")).inputStream
            .use { MailText.bytes(it, limit) }
        if (!complete) attachmentFail("ATTACHMENT_SIZE_UNSUPPORTED")
        bytes
    }

    override fun send(mail: DirectMailbox.Outgoing, beforeSend: () -> Unit) {
        // Everything up to the send itself is certain not to have sent anything, and is reported that way.
        val transport = SMTPSSLTransport(session, URLName("smtps", SMTP_HOST, SMTP_PORT, null, account.address, null))
        try {
            val message = notSent {
                val origin = mail.threadId?.let { id ->
                    folders.open { origin(GmailFolders.conversation(it, id).last()) }
                }
                OutgoingMail.build(session, account.address, mail, origin).also {
                    transport.connect(SMTP_HOST, SMTP_PORT, account.address, account.password)
                }
            }
            beforeSend()
            try {
                transport.sendMessage(message, message.allRecipients)
            } catch (e: MessagingException) {
                val refused = (e as? SendFailedException)?.let(::refused) == true
                val failure = if (refused) ComposioFailure(ComposioError.PROVIDER, outcome = "failed")
                    else ComposioFailure(ComposioError.NETWORK)
                failure.initCause(e)
                throw failure
            }
        } finally {
            runCatching { transport.close() }
        }
    }

    private fun <T> notSent(work: () -> T): T = try { work() } catch (e: ComposioFailure) {
        throw ComposioFailure(e.code, outcome = "failed", diagnostic = e.diagnostic).also { it.initCause(e) }
    } catch (e: MessagingException) {
        throw failure(e, outcome = "failed")
    }

    private fun origin(mail: Message) = OutgoingMail.Origin(mail.getHeader("Message-ID")?.firstOrNull(),
        mail.getHeader("References")?.firstOrNull(), mail.subject)

    internal companion object {
        private const val SMTP_HOST = "smtp.gmail.com"
        private const val SMTP_PORT = 465
        private const val CURSOR = "uid-"
        private const val MAX_THREAD = 50
        private const val NO_ANSWER = -1
        private const val CONNECT_MS = "10000"
        private const val READ_MS = "30000"

        fun uidOf(cursor: String): Long = cursor.removePrefix(CURSOR).takeIf { it != cursor }?.toLongOrNull()
            ?: throw ComposioFailure(ComposioError.PROVIDER)

        /**
         * True only when the server answered and accepted nobody. A connection that closed while the server was
         * about to answer (code -1) may have sent the mail, so that stays unknown.
         */
        fun refused(e: SendFailedException): Boolean = e.validSentAddresses.isNullOrEmpty() &&
            (e as? SMTPSendFailedException)?.returnCode != NO_ANSWER

        fun code(e: MessagingException): ComposioError = when {
            e is AuthenticationFailedException -> ComposioError.AUTH
            e.nextException is IOException -> ComposioError.NETWORK
            else -> ComposioError.PROVIDER
        }

        /** A refused login is the saved app password, not the Composio key: the owner renews it elsewhere. */
        fun failure(e: MessagingException, outcome: String? = null): ComposioFailure {
            val code = code(e)
            return ComposioFailure(code, outcome = outcome,
                diagnostic = SignInEnded.MAIL_PASSWORD.name.takeIf { code == ComposioError.AUTH })
                .also { it.initCause(e) }
        }

        fun properties() = Properties().apply {
            listOf("mail.gimaps", "mail.smtps").forEach {
                put("$it.ssl.checkserveridentity", "true")
                put("$it.ssl.socketFactory", StoppableSockets())
                put("$it.connectiontimeout", CONNECT_MS)
                put("$it.timeout", READ_MS)
                put("$it.writetimeout", READ_MS)
            }
            put("mail.smtps.auth", "true")
            put("mail.gimaps.peek", "true")
        }
    }
}
