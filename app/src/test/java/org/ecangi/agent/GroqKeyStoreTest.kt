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

    @Test fun aLateCredentialCheckCannotVerifyAReplacedOrResavedKey() {
        val first = GroqKeyStore(phone, "exa")
        val other = GroqKeyStore(phone, "exa")
        val proof = org.ecangi.agent.iaaa.diag.ServiceCredentialCheck.Evidence(
            org.ecangi.agent.iaaa.diag.ServiceCredentialCheck.Status.AUTHORIZED, 1000,
            org.ecangi.agent.iaaa.diag.ServiceCredentialCheck.Basis.METADATA)
        first.save("synthetic-first")
        val old = first.credentialSnapshot()!!
        assertTrue(first.recordValidation(old, proof))
        assertEquals(proof, other.validation())
        assertFalse(sealed.getString("exa_key_validation", "").orEmpty().contains("synthetic-first"))
        other.save("synthetic-second")
        assertEquals(null, first.validation())
        assertFalse(first.recordValidation(old, proof.copy(at=2000)))
        other.save("synthetic-first")
        assertFalse(first.recordValidation(old, proof.copy(at=3000)))
        val current = first.credentialSnapshot()!!
        assertTrue(first.recordValidation(current, proof.copy(at=4000)))
        other.clear()
        assertEquals(null, first.validation())
        assertFalse(first.recordValidation(current, proof.copy(at=5000)))
    }

    @Test fun actualRequestEvidenceIsFirstPartyAndBoundToTheCredentialRevision() {
        val store = GroqKeyStore(phone, "exa")
        store.save("synthetic-first")
        val service = org.ecangi.agent.iaaa.diag.Service(org.ecangi.agent.iaaa.diag.Service.Kind.EXA)
        fun request(host: String, key: String) = okhttp3.Request.Builder().url("https://$host/search")
            .header("x-api-key", key).build()
        fun watch(host:String,key:String) = org.ecangi.agent.iaaa.diag.ServiceWatch.observeCredential(
            { GroqKeyStore(phone,it) }, service, request(host,key))
        assertEquals(null,watch("api.exa.ai.attacker.invalid","synthetic-first"))
        assertEquals(null,watch("api.exa.ai","synthetic-wrong"))
        val late = watch("api.exa.ai","synthetic-first")!!
        store.save("synthetic-second")
        late(org.ecangi.agent.iaaa.diag.ServiceCredentialCheck.Status.AUTHORIZED,
            org.ecangi.agent.iaaa.diag.ServiceCredentialCheck.Basis.STRUCTURED_RESPONSE)
        assertEquals(null,store.validation())
        watch("api.exa.ai","synthetic-second")!!(org.ecangi.agent.iaaa.diag.ServiceCredentialCheck.Status.REFUSED,
            org.ecangi.agent.iaaa.diag.ServiceCredentialCheck.Basis.REQUEST_HTTP)
        assertEquals(org.ecangi.agent.iaaa.diag.ServiceCredentialCheck.Status.REFUSED, store.validation()?.status)
    }
}
