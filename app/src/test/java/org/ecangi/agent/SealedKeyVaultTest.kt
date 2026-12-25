package org.ecangi.agent

import android.content.SharedPreferences
import org.ecangi.agent.iaaa.deepmemory.FakePreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.GeneralSecurityException

class SealedKeyVaultTest {
    private class Phone : KeyVaultPhone {
        var file: SharedPreferences? = FakePreferences(mutableMapOf("deepseek_key" to "dummy-deep",
            "gemini_key" to "dummy-gem"))
        val aside = mutableListOf<SharedPreferences>()
        var failures = 0
        var broken: Exception? = null
        var key = PhoneKey.PRESENT
        var works = true
        var copies = true
        var opens = 0
        override fun open(name: String): SharedPreferences {
            opens++
            broken?.takeIf { file != null }?.let { throw it }
            if (failures > 0) { failures--; throw GeneralSecurityException("synthetic: try later") }
            return file ?: FakePreferences().also { file = it }
        }
        override fun holdsCredentials(name: String) = file != null
        override fun key() = key
        override fun keyWorks() = works
        override fun setAside(name: String): Boolean {
            if (copies) { aside += checkNotNull(file); file = null }
            return copies
        }
        override fun pause() = Unit
    }

    private val phone = Phone()
    private val vault = SealedKeyVault(phone, "keys") { assertFalse("dummy" in it) }

    @Test fun aFailureThatPassesLosesNoKeyAndTheSameStoreGoesOn() {
        phone.failures = 1
        assertNull(vault.reading())
        assertEquals("dummy-deep", vault.reading()?.getString("deepseek_key", ""))
        assertEquals("dummy-gem", vault.reading()?.getString("gemini_key", ""))
        assertEquals("opened once, then kept", 2, phone.opens)
        assertTrue(phone.aside.isEmpty())
    }

    @Test fun aNewKeyWaitsForAShortFailureInsteadOfReplacingTheFile() {
        phone.failures = 2
        assertSame(phone.file, vault.writing(mayReplace = true))
        assertTrue(phone.aside.isEmpty())
    }

    @Test fun readingNeverOpensWhenThatWouldCreateANewPhoneKeyOverAnOldFile() {
        for (key in listOf(PhoneKey.GONE, PhoneKey.DOUBTFUL)) {
            phone.key = key
            assertNull(vault.reading())
        }
        assertEquals(0, phone.opens)
        phone.file = null
        assertNotNull("a new installation", vault.reading())
    }

    @Test fun onlyAProvenLossIsSetAsideAndOnlyForAKeyHeEnters() {
        phone.key = PhoneKey.GONE
        val old = phone.file
        assertNull("a store that may not replace", vault.writing(mayReplace = false))
        assertSame(old, phone.file)
        phone.copies = false
        assertNull("no copy, no replacement", vault.writing(mayReplace = true))
        assertSame(old, phone.file)
        phone.copies = true
        val fresh = checkNotNull(vault.writing(mayReplace = true))
        assertEquals(listOf(old), phone.aside)
        assertEquals("", fresh.getString("deepseek_key", ""))
    }

    @Test fun withoutProofNothingIsReplaced() {
        phone.broken = GeneralSecurityException("synthetic: wrong key")
        for (key in listOf(PhoneKey.SILENT, PhoneKey.DOUBTFUL)) {
            phone.key = key
            assertNull(vault.writing(mayReplace = true))
        }
        phone.key = PhoneKey.PRESENT
        phone.works = false
        assertNull("the key itself does not work now", vault.writing(mayReplace = true))
        phone.works = true
        for (passing in listOf(IllegalStateException("synthetic"), java.io.IOException("synthetic"),
            GeneralSecurityException("synthetic"))) {
            phone.broken = passing
            assertNull("three failures prove nothing about the key", vault.writing(mayReplace = true))
        }
        assertTrue(phone.aside.isEmpty())
        phone.broken = GeneralSecurityException("synthetic", javax.crypto.AEADBadTagException("synthetic"))
        assertNotNull("sealed with another key", vault.writing(mayReplace = true))
        assertEquals(1, phone.aside.size)
    }

    @Test fun anOlderStoreDoesNotGoOnWithAFileThatWasSetAside() {
        val other = SealedKeyVault(phone, "keys") { assertFalse("dummy" in it) }
        val before = checkNotNull(other.reading())
        phone.key = PhoneKey.GONE
        assertNotNull(vault.writing(mayReplace = true))
        phone.key = PhoneKey.PRESENT
        val after = checkNotNull(other.reading())
        assertFalse(before === after)
        assertEquals("", after.getString("gemini_key", ""))
    }

    /** Dot's case of 25 December 2026: the fourth attempt would open the file with every key in it. */
    @Test fun aLongerPassingFailureKeepsTheLiveFile() {
        for (passing in listOf(java.io.IOException("synthetic"), GeneralSecurityException("synthetic"))) {
            val fresh = SealedKeyVault(phone, "keys") { assertFalse("dummy" in it) }
            phone.broken = passing
            assertNull(fresh.writing(mayReplace = true))
            phone.broken = null
            assertEquals("dummy-gem", fresh.reading()?.getString("gemini_key", ""))
            assertTrue(phone.aside.isEmpty())
        }
    }

    @Test fun oneMismatchAmongPassingFailuresIsNoProof() {
        phone.failures = 2   // both without a word about the key
        phone.broken = null
        assertNotNull(vault.writing(mayReplace = true))
        assertTrue(phone.aside.isEmpty())
    }
}
