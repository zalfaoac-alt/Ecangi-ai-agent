package org.ecangi.agent

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GroqKeyStoreTest {
    @Test fun encryptedKeyCanBeSavedAndRead() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        // Use Gemini slot so the debug-bundled Groq key cannot override the test value.
        val store = GroqKeyStore(context, "gemini")
        val key = "test_nonsecret_roundtrip"
        try {
            store.save(key)
            assertEquals(key, GroqKeyStore(context, "gemini").read())
            assertFalse(context.getSharedPreferences("ignacio_basic_prefs", 0).contains("gemini_key"))
        } finally {
            store.clear()
        }
    }
}
