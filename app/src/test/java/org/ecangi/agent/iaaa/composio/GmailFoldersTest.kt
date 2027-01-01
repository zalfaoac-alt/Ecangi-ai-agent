package org.ecangi.agent.iaaa.composio

import com.sun.mail.gimap.GmailStore
import com.sun.mail.gimap.protocol.GmailProtocol
import com.sun.mail.imap.protocol.IMAPProtocol
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Collections
import java.util.Properties
import javax.mail.Session
import javax.mail.URLName
import javax.mail.internet.MimeUtility

/** The real mail library against a small server that answers with Gmail's documented extensions. */
class GmailFoldersTest {
    /** The library always encrypts; only this local test server is reached without it. */
    private class Plain(session: Session, url: URLName) : GmailStore(session, url) {
        override fun newIMAPProtocol(host: String, port: Int): IMAPProtocol =
            GmailProtocol(name, host, port, session.properties, false, logger)
    }

    private class Mail(val id: Long, val thread: Long, val subject: String, val flags: String, val label: String)

    private val mails = listOf(Mail(1278455344230334865, 1278455344230334865, "One", "\\Seen", "\\\\Inbox"),
        Mail(1278455344230334866, 1278455344230334865, "Two", "", "\\\\Inbox"),
        Mail(1278455344230334867, 1278455344230334867, "Three", "\\Seen", "\\\\Sent"))
    private val commands = Collections.synchronizedList(mutableListOf<String>())
    private val server = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
    private var password = "abcdefghijklmnop"

    init { Thread { runCatching { while (true) serve(server.accept()) } }.apply { isDaemon = true }.start() }

    @After fun close() = server.close()

    private fun serve(socket: java.net.Socket) = socket.use {
        val input = it.getInputStream().bufferedReader()
        val out = it.getOutputStream()
        fun say(line: String) { out.write((line + "\r\n").toByteArray()); out.flush() }
        say("* OK Gimap ready")
        generateSequence { input.readLine() }.forEach { line ->
            val tag = line.substringBefore(' ')
            val command = line.substringAfter(' ')
            commands += command
            answer(command).forEach(::say)
            val refused = command.startsWith("LOGIN") && password !in command
            say(if (refused) "$tag NO [AUTHENTICATIONFAILED] refused" else "$tag OK done")
        }
    }

    private fun answer(command: String): List<String> = when (command.substringBefore(' ')) {
        "CAPABILITY" -> listOf("* CAPABILITY IMAP4rev1 X-GM-EXT-1")
        "LIST" -> listOf("* LIST (\\HasNoChildren) \"/\" \"INBOX\"",
            "* LIST (\\All \\HasNoChildren) \"/\" \"[Gmail]/Tous\"")
        "EXAMINE" -> listOf("* FLAGS (\\Seen)", "* ${mails.size} EXISTS", "* 0 RECENT", "* OK [UIDVALIDITY 1]",
            "* OK [UIDNEXT 14]")
        "SEARCH" -> listOf("* SEARCH" + mails.indices.filter { matches(command, mails[it]) }
            .joinToString("") { " ${it + 1}" })
        "FETCH" -> if ("BODY" in command) listOf(content(command))
            else numbers(command).map { "* $it FETCH (${fields(it, mails[it - 1])})" }
        "UID" -> listOf("* " + command.split(' ')[2].toInt().minus(10) + " FETCH (UID ${command.split(' ')[2]})")
        else -> emptyList()
    }

    private val report = ByteArray(300) { it.toByte() }
    private val encoded = java.util.Base64.getMimeEncoder().encodeToString(report)
    private val greeting = "Hello مرحبا"
    private val structure = "((\"TEXT\" \"PLAIN\" (\"CHARSET\" \"UTF-8\") NIL NIL " +
        "\"8BIT\" ${greeting.toByteArray().size} 1 NIL NIL NIL)(\"APPLICATION\" \"PDF\" (\"NAME\" \"report.pdf\") NIL NIL \"BASE64\" ${encoded.length} NIL " +
        "(\"ATTACHMENT\" (\"FILENAME\" \"report.pdf\")) NIL) \"MIXED\" (\"BOUNDARY\" \"b\") NIL NIL)"

    /** One mail with a text and a PDF: its structure, its headers, and exactly the bytes that were asked for. */
    private fun content(command: String): String {
        val start = "* ${command.split(' ')[1]} FETCH ("
        val asked = Regex("BODY(?:\\.PEEK)?\\[([^\\]]*)](?:<(\\d+)\\.(\\d+)>)?").find(command)
            ?: return "${start}BODYSTRUCTURE $structure)"
        val (section, from, count) = asked.destructured
        val whole = when {
            section == "1" -> greeting
            section == "2" -> encoded
            section == "2.MIME" -> "Content-Transfer-Encoding: base64\r\n\r\n"
            "(SUBJECT)" in section.uppercase() -> "Subject: ${MimeUtility.encodeText(greeting, "UTF-8", "B")}\r\n\r\n"
            else -> "\r\n"
        }.toByteArray()
        val first = (from.toIntOrNull() ?: 0).coerceAtMost(whole.size)
        val part = whole.copyOfRange(first, minOf(whole.size, first + (count.toIntOrNull() ?: whole.size)))
        val origin = if (from.isEmpty()) "" else "<$from>"
        return "${start}BODY[$section]$origin {${part.size}}\r\n${String(part)})"
    }

    private fun matches(command: String, mail: Mail) = when {
        "X-GM-MSGID" in command -> mail.id.toString() in command
        "X-GM-THRID" in command -> mail.thread.toString() in command
        else -> "is:unread" in command && mail.flags.isEmpty()
    }

    private fun numbers(command: String): List<Int> = command.split(' ')[1].split(',').flatMap {
        val ends = it.split(':').map(String::toInt)
        (ends.first()..ends.last()).toList()
    }

    private fun fields(number: Int, mail: Mail) = "UID ${number + 10} FLAGS (${mail.flags}) " +
        "INTERNALDATE \"2$number-Dec-2026 10:00:00 +0000\" RFC822.SIZE 100 X-GM-MSGID ${mail.id} " +
        "X-GM-THRID ${mail.thread} X-GM-LABELS (\"${mail.label}\") ENVELOPE (NIL \"${mail.subject}\" " +
        "((\"Salma\" NIL \"salma\" \"x.com\")) NIL NIL NIL NIL NIL NIL \"<$number@x>\")"

    private fun mailbox(): GmailImapMailbox {
        val session = Session.getInstance(Properties().apply { put("mail.gimap.peek", "true") })
        val host = server.inetAddress.hostAddress
        val url = URLName("gimap", host, server.localPort, null, "owner@gmail.com", null)
        val folders = GmailFolders({ Plain(session, url) }) {
            it.connect(host, server.localPort, "owner@gmail.com", "abcdefghijklmnop")
        }
        return GmailImapMailbox(checkNotNull(DirectGmailAccount.of("owner@gmail.com", "abcdefghijklmnop")), folders)
    }

    private fun subjects(page: DirectMailbox.Page) =
        GmailReadSummary.compactData(JSONObject().put("messages", page.messages)).getJSONArray("messages").let { rows ->
            (0 until rows.length()).map { rows.getJSONObject(it).getString("subject") }
        }

    @Test fun theNewestMailsComeFirstPageByPageAndNothingIsMarkedRead() {
        val first = mailbox().list(null, 2, null)
        assertEquals(listOf("Three", "Two"), subjects(first))
        val second = mailbox().list(null, 2, first.next)
        assertEquals(listOf("One"), subjects(second))
        assertNull(second.next)
        assertTrue(commands.any { it.startsWith("EXAMINE") && "Tous" in it })   // all mail, found by role, read-only
        assertFalse(commands.any { it.startsWith("SELECT") || it.startsWith("STORE") })
    }

    @Test fun gmailSearchWordsReachGoogleUnchangedAndIdentifiersMatchTheApi() {
        val row = mailbox().list("is:unread", 5, null).messages.getJSONObject(0)
        assertTrue(commands.any { "X-GM-RAW" in it && "is:unread" in it })
        assertEquals(java.lang.Long.toHexString(1278455344230334866), row.getString("messageId"))
        assertEquals(java.lang.Long.toHexString(1278455344230334865), row.getString("threadId"))
        assertEquals("""["INBOX","UNREAD"]""", row.getJSONArray("labelIds").toString())
    }

    @Test fun aWrongPasswordAndAnUnknownMessageAreNamed() {
        val unknown = assertThrows(ComposioFailure::class.java) { mailbox().message("18c0000000000001") }
        assertEquals(ComposioError.NOT_FOUND, unknown.code)
        password = "another"
        val refused = assertThrows(ComposioFailure::class.java) { mailbox().check() }
        assertEquals(ComposioError.AUTH, refused.code)
        assertEquals("the app password, not the Composio key", SignInEnded.MAIL_PASSWORD, SignInEnded.of(refused))
    }

    private val firstId = java.lang.Long.toHexString(1278455344230334865)

    @Test fun anOpenedMailGivesItsTextAndNamesItsFileWithoutDownloadingIt() {
        val mail = mailbox().message(firstId)
        assertEquals(greeting, mail.getString("messageText"))
        val payload = mail.getJSONObject("payload")
        assertTrue(payload.getJSONArray("headers").toString().contains(greeting))   // the encoded subject is readable
        val file = payload.getJSONArray("parts").getJSONObject(0)
        assertEquals("report.pdf", file.getString("filename"))
        assertEquals("application/pdf", file.getString("mimeType"))
        assertEquals("p-1", file.getJSONObject("body").getString("attachmentId"))
        assertFalse(commands.any { "[2]" in it })                                     // the file itself was not fetched
        assertFalse(commands.any { it.startsWith("FETCH") && "BODY[" in it })         // reading marks nothing as read
    }

    @Test fun aConversationComesOldestFirst() {
        val page = mailbox().thread(firstId)
        assertEquals(listOf("1278455344230334865", "1278455344230334866").map { GmailId.fromServer(it.toLong()) },
            (0 until page.messages.length()).map { page.messages.getJSONObject(it).getString("messageId") })
        assertNull(page.next)
    }

    @Test fun anAttachmentArrivesExactlyOrNotAtAll() {
        assertArrayEquals(report, mailbox().attachment(firstId, "p-1", report.size))
        fun failure(part: String, limit: Int) =
            runCatching { mailbox().attachment(firstId, part, limit) }.exceptionOrNull()?.message.orEmpty()
        assertTrue(failure("p-1", report.size - 1).contains("ATTACHMENT_SIZE_UNSUPPORTED"))
        assertTrue(failure("p-7", report.size).contains("ATTACHMENT_NOT_FOUND"))
    }

    @Test fun aReplyToAMissingConversationIsCertainlyNotSent() {
        var reachedSend = false
        val people = DirectMailbox.People(listOf("a@x.com"), emptyList(), emptyList())
        val reply = DirectMailbox.Outgoing(people, null, "text", "18c0000000000001", null)
        val failure = assertThrows(ComposioFailure::class.java) { mailbox().send(reply) { reachedSend = true } }
        assertEquals(ComposioError.NOT_FOUND, failure.code)
        assertEquals("failed", failure.outcome)
        assertFalse(reachedSend)
    }
}
