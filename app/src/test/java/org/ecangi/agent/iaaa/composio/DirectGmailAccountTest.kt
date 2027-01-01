package org.ecangi.agent.iaaa.composio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectGmailAccountTest {
    @Test fun googlesSpacedPasswordIsAcceptedAndSurvivesSaving() {
        val account = checkNotNull(DirectGmailAccount.of(" owner@gmail.com ", "abcd efgh ijkl\u00a0mnop"))
        assertEquals("abcdefghijklmnop", account.password)
        assertEquals(account.identity, DirectGmailAccount.fromJson(account.toJson())?.identity)
        assertTrue(ComposioClient.id(account.id))
        assertFalse(account.id.contains("owner"))
        assertFalse(account.identity.contains("abcd"))
    }

    @Test fun anOrdinaryPasswordOrWrongAddressIsRefused() {
        assertNull(DirectGmailAccount.of("owner@gmail.com", "MyPassword2026!"))
        assertNull(DirectGmailAccount.of("owner", "abcdefghijklmnop"))
        assertNull(DirectGmailAccount.of("a@b.c\r\nX: y", "abcdefghijklmnop"))
        assertNull(DirectGmailAccount.fromJson(""))
    }
}
