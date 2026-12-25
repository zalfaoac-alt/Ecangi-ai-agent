package org.ecangi.agent

import org.ecangi.agent.iaaa.deepmemory.FakePhone
import org.ecangi.agent.iaaa.deepmemory.FakePreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.file.Files

class GroqKeyStoreTest {
    private val phone = FakePhone(Files.createTempDirectory("key-store").toFile())
    private val sealed = FakePreferences()
    private var opens = true

    @Before fun storage() { GroqKeyStore.testStorage = { if (opens) sealed else null } }
    @After fun end() { GroqKeyStore.testStorage = null }

    private fun plain() = phone.getSharedPreferences("ignacio_basic_prefs", 0)

    @Test fun aClosedStorageSaysSoAndTheKeyIsThereWhenItOpensAgain() {
        val store = GroqKeyStore(phone, "deepseek")
        store.save("dummy-deep")
        assertFalse(store.unavailable)
        opens = false
        assertTrue(store.unavailable)
        assertEquals("", store.read())
        assertTrue("nothing is saved in plaintext instead", runCatching { store.save("dummy-new") }.isFailure)
        assertTrue(runCatching { store.clear() }.isFailure)
        assertTrue(plain().all.isEmpty())
        opens = true
        assertEquals("the same store, without a restart", "dummy-deep", store.read())
        store.clear()
        assertEquals("", store.read())
    }

    @Test fun whoMustKnowTheDifferenceIsToldThatItIsClosed() {
        opens = false
        assertTrue(runCatching { GroqKeyStore(phone, "dynamic_provider_registry").read() }.isFailure)
        assertTrue(runCatching { GroqKeyStore(phone, "backup_model", preserveOnFailure = true).read() }.isFailure)
        opens = true
        assertEquals("", GroqKeyStore(phone, "backup_model", preserveOnFailure = true).read())
    }

    @Test fun anOldPlaintextKeyMovesIntoTheSealedStorageOnlyWhenItIsOpen() {
        plain().edit().putString("gemini_key", "dummy-old").commit()
        opens = false
        assertEquals("", GroqKeyStore(phone, "gemini").read())
        assertEquals("dummy-old", plain().getString("gemini_key", ""))
        opens = true
        assertEquals("dummy-old", GroqKeyStore(phone, "gemini").read())
        assertFalse(plain().contains("gemini_key"))
        assertEquals("dummy-old", sealed.getString("gemini_key", ""))
    }

    @Test fun oneServicesKeyIsRemovedWithoutTheOthers() {
        listOf("deepseek", "composio", "free_model_groq").forEach { GroqKeyStore(phone, it).save("dummy-$it") }
        listOf("composio", "free_model_groq").forEach { GroqKeyStore(phone, it).clear() }
        assertEquals("", GroqKeyStore(phone, "composio").read())
        assertEquals("", GroqKeyStore(phone, "free_model_groq").read())
        assertEquals("dummy-deepseek", GroqKeyStore(phone, "deepseek").read())
    }

    @Test fun anUnreadableLegacyFileOrATooLongKeyChangesNothing() {
        java.io.File(phone.noBackupFilesDir, "groq-key.enc").writeText("synthetic")
        val store = GroqKeyStore(phone)
        assertEquals("", store.read())
        assertTrue(runCatching { store.save("x".repeat(513)) }.isFailure)
        assertTrue(runCatching { GroqKeyStore(phone, "free_model_groq").save("x".repeat(4097)) }.isFailure)
        assertTrue(sealed.all.isEmpty())
        assertTrue("an unknown service", runCatching { GroqKeyStore(phone, "other") }.isFailure)
    }
}
