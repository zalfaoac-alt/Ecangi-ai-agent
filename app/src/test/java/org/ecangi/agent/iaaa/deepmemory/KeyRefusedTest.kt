package org.ecangi.agent.iaaa.deepmemory

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.ProviderException
import javax.crypto.AEADBadTagException
import javax.crypto.IllegalBlockSizeException
import javax.crypto.SecretKey

class KeyRefusedTest {
    @get:Rule val tmp = TemporaryFolder()

    /** A key whose store answers, or refuses the work. */
    private class PhoneKey : SecretKey {
        @Volatile var refuses = false
        override fun getAlgorithm() = "AES"
        override fun getFormat() = "RAW"
        override fun getEncoded(): ByteArray? = if (refuses) null else ByteArray(32) { 7 }
    }

    private val key = PhoneKey()
    private val file get() = File(tmp.root, "projects.json")
    private val older = """{"value":"older"}"""
    private val newest = """{"value":"newest"}"""

    @Before fun setup() { reset(); DeviceKey.override = { key } }
    @After fun cleanup() { reset(); DeviceKey.override = null }
    private fun reset() { SecureJson.vault = null; SecureJson.setAside = null; SecureJson.recovered = null; SecureJson.acknowledgedAt = 0 }

    @Test fun aStoreThatRefusesOnceIsAskedAgain() {
        var asked = 0
        assertEquals("open", KeyRefused.asking { asked += 1; if (asked < 3) throw IllegalBlockSizeException() else "open" })
        assertEquals(3, asked)
        asked = 0
        assertThrows(KeyRefused::class.java) { KeyRefused.asking { asked += 1; throw ProviderException("busy") } }
        assertEquals(3, asked)
    }

    @Test fun damageIsReportedAtOnceAndIsNoRefusal() {
        var asked = 0
        assertThrows(AEADBadTagException::class.java) { KeyRefused.asking { asked += 1; throw AEADBadTagException() } }
        assertEquals(1, asked)
        assertFalse(KeyRefused.isRefusal(AEADBadTagException().apply { initCause(ProviderException("tag")) }))
        assertFalse(KeyRefused.isRefusal(IllegalArgumentException("cut short")))
        val sealed = MemoryCrypto.seal(key, newest.toByteArray())
        (5 until sealed.size).forEach { size ->
            val e = runCatching { MemoryCrypto.open(key, sealed.copyOf(size)) }.exceptionOrNull()
            assertTrue("$size: $e", e != null && e !is KeyRefused)
        }
    }

    /** The newest record of a vault: not set aside, not replaced by the previous one, and there again afterwards. */
    @Test fun aRefusalLosesNothingFromTheVault() {
        val vault = InMemoryVault(tmp.root)
        SecureJson.vault = vault
        SecureJson.write(file, older)
        SecureJson.write(file, newest)
        val kept = vault.load("projects.json")!!
        key.refuses = true
        assertThrows(KeyRefused::class.java) { SecureJson.text(file) }
        assertThrows(SecureJson.Damaged::class.java) { SecureJson.write(file, older) }
        key.refuses = false
        assertArrayEquals(kept.body, vault.load("projects.json")!!.body)
        assertNull(vault.lastAsideAt("projects.json"))
        assertNull(SecureJson.setAside)
        assertNull(SecureJson.recovered)
        assertEquals(newest, SecureJson.text(file))
    }

    @Test fun aRefusalLosesNothingFromAFile() {
        val loose = File(tmp.root, "loose.json")
        SecureJson.write(loose, older)
        SecureJson.write(loose, newest)
        val names = tmp.root.list()!!.toSet()
        key.refuses = true
        assertThrows(KeyRefused::class.java) { SecureJson.text(loose) }
        assertThrows(SecureJson.Damaged::class.java) { SecureJson.write(loose, older) }
        assertThrows(KeyRefused::class.java) {
            ArchiveFiles.passphrase(File(tmp.root, "archive-key.enc").apply { key.refuses = false; ArchiveFiles.passphrase(this, key); key.refuses = true }, key)
        }
        key.refuses = false
        assertEquals(names + "archive-key.enc", tmp.root.list()!!.toSet())
        assertEquals(newest, SecureJson.text(loose))
    }
}
