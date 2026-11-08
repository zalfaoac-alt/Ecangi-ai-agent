package org.ecangi.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class GroqKeyStoreTest {
    @Test fun encryptedKeyCanBeSavedAndRead() {
        val context = RuntimeEnvironment.getApplication()
        val store = GroqKeyStore(context)
        val key = "gsk_test_nonsecret_roundtrip"
        store.save(key)
        assertEquals(key, GroqKeyStore(context).read())
        assertFalse(context.getSharedPreferences("ignacio_basic_prefs", 0).contains("groq_key"))
        store.clear()
    }
}
