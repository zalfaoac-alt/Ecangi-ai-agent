package org.ecangi.agent.iaaa.composio

import com.sun.mail.gimap.GmailFolder
import com.sun.mail.gimap.GmailMessage
import com.sun.mail.gimap.GmailMsgIdTerm
import com.sun.mail.gimap.GmailSSLStore
import com.sun.mail.gimap.GmailThrIdTerm
import com.sun.mail.imap.IMAPFolder
import java.io.IOException
import javax.mail.FetchProfile
import javax.mail.Flags
import javax.mail.Folder
import javax.mail.Message
import javax.mail.MessagingException
import javax.mail.Session
import javax.mail.Store
import javax.mail.URLName
import javax.mail.search.SearchTerm
import org.ecangi.agent.iaaa.diag.ServiceWatch

/** One read-only visit to the mailbox, always closed again, and how messages are found in it. */
internal class GmailFolders(private val store: () -> Store, private val connect: (Store) -> Unit) {
    constructor(session: Session, account: DirectGmailAccount) : this(
        { GmailSSLStore(session, URLName("gimaps", IMAP_HOST, IMAP_PORT, null, account.address, null)) },
        { it.connect(IMAP_HOST, IMAP_PORT, account.address, account.password) })

    fun <T> open(work: (IMAPFolder) -> T): T = ServiceWatch.mailbox { opened(work) }

    private fun <T> opened(work: (IMAPFolder) -> T): T {
        val store = store()
        return try {
            connect(store)
            // "All Mail" has a translated name, so it is found by its role; Inbox when he hid it from mail apps.
            val listed = store.defaultFolder.list("*").filterIsInstance<IMAPFolder>()
            val all = listed.firstOrNull { ALL in it.attributes }
            val folder = all ?: store.getFolder("INBOX") as IMAPFolder
            folder.open(Folder.READ_ONLY)
            work(folder)
        } catch (e: MessagingException) {
            throw ComposioFailure(GmailImapMailbox.code(e)).also { it.initCause(e) }
        } catch (e: IOException) {
            throw e as? ComposioFailure ?: ComposioFailure(ComposioError.NETWORK).also { it.initCause(e) }
        } finally {
            runCatching { store.close() }
        }
    }

    companion object {
        private const val IMAP_HOST = "imap.gmail.com"
        private const val IMAP_PORT = 993
        private const val ALL = "\\All"

        fun one(folder: IMAPFolder, id: String): Message =
            found(folder, GmailMsgIdTerm(GmailId.toServer(id))).first()

        fun conversation(folder: IMAPFolder, id: String): List<Message> =
            found(folder, GmailThrIdTerm(GmailId.toServer(id))).sortedBy { it.receivedDate }

        private fun found(folder: IMAPFolder, term: SearchTerm): List<Message> = folder.search(term).toList()
            .ifEmpty { throw ComposioFailure(ComposioError.NOT_FOUND) }.also { fetch(folder, it) }

        fun fetch(folder: IMAPFolder, mails: List<Message>) {
            if (mails.isEmpty()) return
            folder.fetch(mails.toTypedArray(), FetchProfile().apply {
                add(FetchProfile.Item.ENVELOPE)
                add(FetchProfile.Item.FLAGS)
                add(GmailFolder.FetchProfileItem.MSGID)
                add(GmailFolder.FetchProfileItem.THRID)
                add(GmailFolder.FetchProfileItem.LABELS)
            })
        }

        fun ids(mail: Message): MailMessageJson.Ids = (mail as GmailMessage).let {
            MailMessageJson.Ids(GmailId.fromServer(it.msgId), GmailId.fromServer(it.thrId),
                it.labels.orEmpty().toList(), !it.isSet(Flags.Flag.SEEN))
        }
    }
}
