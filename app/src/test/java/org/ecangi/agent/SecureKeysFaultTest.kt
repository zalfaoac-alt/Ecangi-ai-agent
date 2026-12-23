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

    private fun open(vararg faults: Exception, resetWorks: Boolean = true): String? {
        opened = 0
        resets = 0
        return SecureKeysFault.open({ faults.getOrNull(opened++)?.let { throw it } ?: "keys" },
            { resets++; resetWorks }, {}, {})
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
        assertEquals("keys", open(AEADBadTagException()))
        assertEquals(1, resets)
        assertEquals("keys", open(GeneralSecurityException("wrapped", UnrecoverableKeyException())))
        assertEquals(1, resets)
        assertEquals("keys", open(KeyStoreException("busy"), AEADBadTagException()))
        assertEquals(1, resets)
        assertNull(open(AEADBadTagException(), resetWorks = false))
        assertNull(open(AEADBadTagException(), AEADBadTagException()))
    }

    @Test fun onlyAnUnusableKeyIsPermanent() {
        assertTrue(SecureKeysFault.permanent(AEADBadTagException()))
        assertFalse(SecureKeysFault.permanent(KeyStoreException()))
        assertFalse(SecureKeysFault.permanent(GeneralSecurityException()))
    }
}
