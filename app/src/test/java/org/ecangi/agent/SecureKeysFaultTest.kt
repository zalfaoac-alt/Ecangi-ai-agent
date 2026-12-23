package org.ecangi.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStoreException
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException

class SecureKeysFaultTest {
    private var opened = 0
    private var resets = 0

    private fun open(vararg faults: Exception, resetWorks: Boolean = true,
                     entering: Boolean = false): String? {
        opened = 0
        resets = 0
        return SecureKeysFault.open({ faults.getOrNull(opened++)?.let { throw it } ?: "keys" },
            { resets++; resetWorks }, {}, {}, entering)
    }

    @Test fun aPassingKeystoreFaultNeverErasesTheKeys() {
        assertEquals("keys", open(KeyStoreException("busy")))
        assertEquals(0, resets)
        assertNull(open(KeyStoreException("busy"), GeneralSecurityException("still busy")))
        assertEquals("unavailable now, nothing erased", 0, resets)
        assertNull(open(IOException("disk"), IOException("disk")))
        assertEquals(0, resets)
    }

    @Test fun aFileWhoseAndroidKeyIsGoneIsStartedAfresh() {
        assertEquals("keys", open(AEADBadTagException(), GeneralSecurityException("x", AEADBadTagException())))
        assertEquals(1, resets)
        assertNull(open(AEADBadTagException(), AEADBadTagException(), resetWorks = false))
        assertNull(open(AEADBadTagException(), AEADBadTagException(), AEADBadTagException()))
    }

    @Test fun oneBadReadOrAnUnrecoverableKeyIsNotProof() {
        assertEquals("keys", open(AEADBadTagException()))
        assertEquals(0, resets)
        assertNull(open(KeyStoreException("busy"), AEADBadTagException()))
        assertEquals(0, resets)
        // Android wraps a Keystore that is only failing now in this exception.
        assertNull(open(UnrecoverableKeyException(), UnrecoverableKeyException()))
        assertEquals(0, resets)
    }

    @Test fun onlyTheOwnerEnteringAKeyMayReplaceAStoreThatKeepsFailing() {
        assertEquals("keys", open(UnrecoverableKeyException(), KeyStoreException(), entering = true))
        assertEquals(1, resets)
        assertEquals("keys", open(UnrecoverableKeyException(), entering = true))
        assertEquals("the retry worked", 0, resets)
        assertNull(open(IOException("full"), IOException("full"), entering = true))
        assertEquals("a full disk is not a key fault", 0, resets)
    }

    @Test fun onlyAnUnusableKeyIsPermanent() {
        assertTrue(SecureKeysFault.permanent(AEADBadTagException()))
        assertFalse(SecureKeysFault.permanent(KeyStoreException()))
        assertFalse(SecureKeysFault.permanent(GeneralSecurityException()))
    }
}
