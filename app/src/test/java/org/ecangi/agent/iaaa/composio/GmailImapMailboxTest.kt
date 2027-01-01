package org.ecangi.agent.iaaa.composio

import com.sun.mail.smtp.SMTPSendFailedException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.UnknownHostException
import javax.mail.AuthenticationFailedException
import javax.mail.MessagingException
import javax.mail.SendFailedException
import javax.mail.internet.InternetAddress

/** The live connection needs the owner's own mailbox; these are the rules around it. */
class GmailImapMailboxTest {
    @Test fun bothConnectionsVerifyTheServerAndReadingMarksNothing() {
        val p = GmailImapMailbox.properties()
        assertEquals("true", p["mail.gimaps.ssl.checkserveridentity"])
        assertEquals("true", p["mail.smtps.ssl.checkserveridentity"])
        assertEquals("true", p["mail.gimaps.peek"])
        assertNotNull(p["mail.smtps.timeout"])
    }

    @Test fun failuresAreNamed() {
        assertEquals(ComposioError.AUTH, GmailImapMailbox.code(AuthenticationFailedException("no")))
        assertEquals(ComposioError.NETWORK, GmailImapMailbox.code(MessagingException("x", UnknownHostException("h"))))
        assertEquals(ComposioError.PROVIDER, GmailImapMailbox.code(MessagingException("x")))
    }

    private fun answer(code: Int) = SMTPSendFailedException("DATA", code, "x", null, null, null, null)

    @Test fun onlyAClearRefusalCountsAsNotSent() {
        assertTrue(GmailImapMailbox.refused(answer(550)))
        assertFalse(GmailImapMailbox.refused(answer(-1)))   // the line dropped: it may have been sent
        val partly = SendFailedException("x", null, arrayOf(InternetAddress("a@x.com")), null, null)
        assertFalse(GmailImapMailbox.refused(partly))
    }

    @Test fun aForeignPageCursorIsRefused() {
        assertEquals(42L, GmailImapMailbox.uidOf("uid-42"))
        listOf("42", "uid-", "token").forEach {
            assertThrows(ComposioFailure::class.java) { GmailImapMailbox.uidOf(it) }
        }
    }
}
