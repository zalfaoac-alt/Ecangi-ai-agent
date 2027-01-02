package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.AlgorithmParameters
import java.security.Key
import java.security.ProviderException
import java.security.SecureRandom
import java.security.spec.AlgorithmParameterSpec
import javax.crypto.Cipher
import javax.crypto.CipherSpi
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

    /** The key store of Android 8 and 9: of more than two 64 KB parts given at once, only the first and last return. */
    private class OldKeyStore : CipherSpi() {
        private fun answer(input: ByteArray, from: Int, size: Int): ByteArray {
            val parts = input.copyOfRange(from, from + size).toList().chunked(64 * 1024)
            return (if (parts.size > 2) parts.first() + parts.last() else parts.flatten()).toByteArray()
        }
        override fun engineUpdate(input: ByteArray, from: Int, size: Int): ByteArray = answer(input, from, size)
        override fun engineDoFinal(input: ByteArray?, from: Int, size: Int): ByteArray =
            if (input == null) ByteArray(0) else answer(input, from, size)
        override fun engineUpdate(i: ByteArray, f: Int, n: Int, o: ByteArray, at: Int) = error("unused")
        override fun engineDoFinal(i: ByteArray, f: Int, n: Int, o: ByteArray, at: Int) = error("unused")
        override fun engineInit(mode: Int, key: Key, random: SecureRandom?) = Unit
        override fun engineInit(mode: Int, key: Key, spec: AlgorithmParameterSpec?, random: SecureRandom?) = Unit
        override fun engineInit(mode: Int, key: Key, params: AlgorithmParameters?, random: SecureRandom?) = Unit
        override fun engineSetMode(mode: String) = Unit
        override fun engineSetPadding(padding: String) = Unit
        override fun engineGetBlockSize() = 16
        override fun engineGetOutputSize(size: Int) = size
        override fun engineGetIV() = ByteArray(12)
        override fun engineGetParameters(): AlgorithmParameters? = null
    }

    private fun oldPhone() = object : Cipher(OldKeyStore(), Cipher.getInstance("AES").provider, "AES") {}.apply {
        init(Cipher.ENCRYPT_MODE, key) }

    @Test fun aLongRecordIsSealedWholeAlsoWhereTheKeyStoreDropsItsMiddle() {
        val long = ByteArray(300_000) { (it % 251).toByte() }
        assertTrue("the old phone does drop it", oldPhone().doFinal(long).size < long.size)
        assertArrayEquals(long, MemoryCrypto.whole(oldPhone(), long, 0, long.size))
        assertArrayEquals(long.copyOfRange(17, long.size), MemoryCrypto.whole(oldPhone(), long, 17, long.size - 17))
        assertThrows(ProviderException::class.java) { MemoryCrypto.whole(oldPhone(), long, 0, long.size + 16) }
    }

    @Test fun everyLengthComesBackWhole() = listOf(0, 1, 32_767, 32_768, 32_769, 131_073, 2_000_001).forEach { size ->
        val plain = ByteArray(size) { (it % 253).toByte() }
        assertArrayEquals("$size", plain, MemoryCrypto.open(key, MemoryCrypto.seal(key, plain)))
    }
}
