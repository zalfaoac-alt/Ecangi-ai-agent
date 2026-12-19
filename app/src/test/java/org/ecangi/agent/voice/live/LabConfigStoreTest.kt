package org.ecangi.agent.voice.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import javax.crypto.KeyGenerator

class LabConfigStoreTest {
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test fun theSealedFileDoesNotContainTheConfiguration() {
        val raw = """{"api_key":"AIza-synthetic-not-a-key"}"""
        val sealed = LabConfigStore.encode(raw, key)
        assertFalse(String(sealed, Charsets.ISO_8859_1).contains("AIza"))
        assertEquals(raw, LabConfigStore.decode(sealed, key))
    }

    @Test fun offThePhoneWithoutAKeyTheTextStaysReadable() {
        assertEquals("x", LabConfigStore.decode(LabConfigStore.encode("x", null), null))
    }

    @Test fun aSealedFileCannotBeOpenedWithoutTheKey() {
        val sealed = LabConfigStore.encode("secret", key)
        try {
            LabConfigStore.decode(sealed, null)
            fail()
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("KEY_UNAVAILABLE"))
        }
    }
}
