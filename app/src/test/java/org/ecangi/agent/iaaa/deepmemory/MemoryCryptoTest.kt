package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.*
import org.junit.Test
import javax.crypto.KeyGenerator

class MemoryCryptoTest {
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test fun sealedDataOpensOnlyWithItsKeyAndUntouched() {
        val sealed = MemoryCrypto.seal(key, "يسكن في زوق مصبح".toByteArray())
        assertTrue(MemoryCrypto.isSealed(sealed))
        assertFalse(String(sealed, Charsets.ISO_8859_1).contains("زوق"))
        assertEquals("يسكن في زوق مصبح", String(MemoryCrypto.open(key, sealed)))
        val other = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        assertTrue(runCatching { MemoryCrypto.open(other, sealed) }.isFailure)
        val tampered = sealed.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        assertTrue(runCatching { MemoryCrypto.open(key, tampered) }.isFailure)
    }

    @Test fun backupOpensWithThePassphraseOnly() {
        val salt = MemoryCrypto.newSalt()
        val k = MemoryCrypto.passphraseKey("correct horse".toCharArray(), salt, 20_000)
        val file = MemoryCrypto.sealBackup(k, salt, "{\"facts\":[]}".toByteArray(), 20_000)
        assertTrue(MemoryCrypto.isBackup(file))
        assertEquals("{\"facts\":[]}", String(MemoryCrypto.openBackup("correct horse".toCharArray(), file)))
        val wrong = runCatching { MemoryCrypto.openBackup("wrong pass".toCharArray(), file) }.exceptionOrNull()
        assertTrue(wrong is IllegalArgumentException)
        val badHeader = file.copyOf().also { it[10] = (it[10] + 1).toByte() }  // salt is authenticated too
        assertTrue(runCatching { MemoryCrypto.openBackup("correct horse".toCharArray(), badHeader) }.isFailure)
    }
}
