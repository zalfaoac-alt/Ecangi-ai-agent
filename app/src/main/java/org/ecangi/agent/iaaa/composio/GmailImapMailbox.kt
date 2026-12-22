package org.ecangi.agent.iaaa.composio

import com.sun.mail.gimap.GmailFolder
import com.sun.mail.gimap.GmailMessage
import com.sun.mail.gimap.GmailMsgIdTerm
import com.sun.mail.gimap.GmailRawSearchTerm
import com.sun.mail.gimap.GmailSSLStore
import com.sun.mail.gimap.GmailThrIdTerm
import com.sun.mail.imap.IMAPFolder
import com.sun.mail.smtp.SMTPSSLTransport
import com.sun.mail.smtp.SMTPSendFailedException
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Properties
import javax.mail.AuthenticationFailedException
import javax.mail.FetchProfile
import javax.mail.Flags
import javax.mail.Folder
import javax.mail.Message
import javax.mail.MessagingException
import javax.mail.Part
import javax.mail.SendFailedException
import javax.mail.Session
import javax.mail.URLName
import javax.mail.search.SearchTerm

/**
 * Gmail over its own mail servers, with the maintained JavaMail library and its Gmail extension. The mailbox is always
 * opened read-only, so reading a message in Eagle never marks it read. Both connections are encrypted and verified.
 */
internal class GmailImapMailbox(private val account: DirectGmailAccount) : DirectMailbox {
    private val session: Session = Session.getInstance(properties())

    init { OutgoingMail.handlers() }

    override fun check() = inFolder { }

    override fun list(query: String?, max: Int, cursor: String?): DirectMailbox.Page = inFolder { folder ->
        val before = cursor?.let(::uidOf)
        val found = if (query == null) null else folder.search(GmailRawSearchTerm(query)).toList()
        val limit = before?.let { folder.getMessageByUID(it)?.messageNumber ?: throw ComposioFailure(ComposioError.PROVIDER) }
            ?: (folder.messageCount + 1)
        val numbers = (found?.map { it.messageNumber } ?: (maxOf(1, limit - max - 1) until limit).toList())
            .filter { it < limit }.sortedDescending()
        val page = numbers.take(max).map(folder::getMessage)
        fetch(folder, page)
        val rows = JSONArray()
        page.forEach { rows.put(MailMessageJson.row(it, ids(it))) }
        DirectMailbox.Page(rows, page.lastOrNull()?.takeIf { numbers.size > max }?.let { CURSOR + folder.getUID(it) })
    }

    override fun message(id: String): JSONObject = inFolder { folder ->
        one(folder, id).let { MailMessageJson.full(it, ids(it)) }
    }

    override fun thread(id: String): JSONArray = inFolder { folder ->
        val mails = conversation(folder, id)
        // The newest messages matter most when a very long conversation is cut.
        JSONArray().also { out -> mails.takeLast(MAX_THREAD).forEach { out.put(MailMessageJson.full(it, ids(it))) } }
    }

    override fun attachment(messageId: String, partId: String, limit: Int): ByteArray = inFolder { folder ->
        var part: Part? = null
        MailMessageJson.walk(one(folder, messageId)) { candidate, path -> if (path == partId) part = candidate }
        val (bytes, complete) = (part ?: attachmentFail("ATTACHMENT_NOT_FOUND")).inputStream
            .use { MailMessageJson.bytes(it, limit) }
        if (!complete) attachmentFail("ATTACHMENT_SIZE_UNSUPPORTED")
        bytes
    }

    override fun send(mail: DirectMailbox.Outgoing, beforeSend: () -> Unit) {
        // Everything up to the send itself is certain not to have sent anything, and is reported that way.
        val transport = SMTPSSLTransport(session, URLName("smtps", SMTP_HOST, SMTP_PORT, null, account.address, null))
        try {
            val message = notSent {
                val origin = mail.threadId?.let { id -> inFolder { origin(conversation(it, id).last()) } }
                OutgoingMail.build(session, account.address, mail, origin).also {
                    transport.connect(SMTP_HOST, SMTP_PORT, account.address, account.password)
                }
            }
            beforeSend()
            try {
                transport.sendMessage(message, message.allRecipients)
            } catch (e: SendFailedException) {
                throw ComposioFailure(ComposioError.PROVIDER, outcome = "failed".takeIf { refused(e) })
            } catch (_: MessagingException) {
                throw ComposioFailure(ComposioError.NETWORK)
            }
        } finally {
            runCatching { transport.close() }
        }
    }

    private fun <T> notSent(work: () -> T): T = try { work() } catch (e: ComposioFailure) {
        throw ComposioFailure(e.code, outcome = "failed")
    } catch (e: MessagingException) {
        throw ComposioFailure(code(e), outcome = "failed")
    }

    private fun origin(mail: Message) = OutgoingMail.Origin(mail.getHeader("Message-ID")?.firstOrNull(),
        mail.getHeader("References")?.firstOrNull(), mail.subject)

    private fun one(folder: IMAPFolder, id: String): Message =
        found(folder, GmailMsgIdTerm(GmailId.toServer(id))).first()

    private fun conversation(folder: IMAPFolder, id: String): List<Message> =
        found(folder, GmailThrIdTerm(GmailId.toServer(id))).sortedBy { it.receivedDate }

    private fun found(folder: IMAPFolder, term: SearchTerm): List<Message> = folder.search(term).toList()
        .ifEmpty { throw ComposioFailure(ComposioError.NOT_FOUND) }.also { fetch(folder, it) }

    private fun fetch(folder: IMAPFolder, mails: List<Message>) {
        if (mails.isEmpty()) return
        folder.fetch(mails.toTypedArray(), FetchProfile().apply {
            add(FetchProfile.Item.ENVELOPE)
            add(FetchProfile.Item.FLAGS)
            add(GmailFolder.FetchProfileItem.MSGID)
            add(GmailFolder.FetchProfileItem.THRID)
            add(GmailFolder.FetchProfileItem.LABELS)
        })
    }

    private fun ids(mail: Message): MailMessageJson.Ids = (mail as GmailMessage).let {
        MailMessageJson.Ids(GmailId.fromServer(it.msgId), GmailId.fromServer(it.thrId), it.labels.orEmpty().toList(),
            !it.isSet(Flags.Flag.SEEN))
    }

    private fun <T> inFolder(work: (IMAPFolder) -> T): T {
        val store = GmailSSLStore(session, URLName("gimaps", IMAP_HOST, IMAP_PORT, null, account.address, null))
        return try {
            store.connect(IMAP_HOST, IMAP_PORT, account.address, account.password)
            // "All Mail" has a translated name, so it is found by its role; Inbox when he hid it from mail apps.
            val all = store.defaultFolder.list("*").filterIsInstance<IMAPFolder>().firstOrNull { ALL in it.attributes }
            val folder = all ?: store.getFolder("INBOX") as IMAPFolder
            folder.open(Folder.READ_ONLY)
            work(folder)
        } catch (e: MessagingException) {
            throw ComposioFailure(code(e))
        } catch (e: ComposioFailure) {
            throw e
        } catch (_: IOException) {
            throw ComposioFailure(ComposioError.NETWORK)
        } finally {
            runCatching { store.close() }
        }
    }

    internal companion object {
        private const val IMAP_HOST = "imap.gmail.com"
        private const val IMAP_PORT = 993
        private const val SMTP_HOST = "smtp.gmail.com"
        private const val SMTP_PORT = 465
        private const val ALL = "\\All"
        private const val CURSOR = "uid-"
        private const val MAX_THREAD = 50
        private const val NO_ANSWER = -1
        private const val CONNECT_MS = "10000"
        private const val READ_MS = "30000"

        fun uidOf(cursor: String): Long = cursor.removePrefix(CURSOR).takeIf { it != cursor }?.toLongOrNull()
            ?: throw ComposioFailure(ComposioError.PROVIDER)

        /**
         * True only when the server answered and accepted nobody. A connection that closed while the server was about to
         * answer (code -1) may have sent the mail, so that stays unknown.
         */
        fun refused(e: SendFailedException): Boolean = e.validSentAddresses.isNullOrEmpty() &&
            (e as? SMTPSendFailedException)?.returnCode != NO_ANSWER

        fun code(e: MessagingException): ComposioError = when {
            e is AuthenticationFailedException -> ComposioError.AUTH
            e.nextException is IOException -> ComposioError.NETWORK
            else -> ComposioError.PROVIDER
        }

        fun properties() = Properties().apply {
            listOf("mail.gimaps", "mail.smtps").forEach {
                put("$it.ssl.checkserveridentity", "true")
                put("$it.connectiontimeout", CONNECT_MS)
                put("$it.timeout", READ_MS)
                put("$it.writetimeout", READ_MS)
            }
            put("mail.smtps.auth", "true")
            put("mail.gimaps.peek", "true")
        }
    }
}
