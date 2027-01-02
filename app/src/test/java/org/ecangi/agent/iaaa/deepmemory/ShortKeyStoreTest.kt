package org.ecangi.agent.iaaa.deepmemory

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.AlgorithmParameters
import java.security.Key
import java.security.Provider
import java.security.SecureRandom
import java.security.Security
import java.security.spec.AlgorithmParameterSpec
import javax.crypto.Cipher
import javax.crypto.CipherSpi
import javax.crypto.spec.SecretKeySpec

private const val GCM = "AES/GCM/NoPadding"
private var gives = Int.MAX_VALUE

/** Real encryption whose last answer is cut to [gives] bytes, as a failing key store would. */
class ShortAnswer : CipherSpi() {
    private val real = Cipher.getInstance(GCM, "SunJCE")
    override fun engineUpdate(input: ByteArray, from: Int, size: Int): ByteArray? = real.update(input, from, size)
    override fun engineDoFinal(input: ByteArray?, from: Int, size: Int): ByteArray =
        (if (input == null) real.doFinal() else real.doFinal(input, from, size)).let {
            it.copyOf(minOf(it.size, gives)) }
    override fun engineUpdate(i: ByteArray, f: Int, n: Int, o: ByteArray, at: Int) = error("unused")
    override fun engineDoFinal(i: ByteArray, f: Int, n: Int, o: ByteArray, at: Int) = error("unused")
    override fun engineInit(mode: Int, key: Key, random: SecureRandom?) = real.init(mode, key)
    override fun engineInit(mode: Int, key: Key, spec: AlgorithmParameterSpec?, random: SecureRandom?) = real.init(
        mode, key, spec)
    override fun engineInit(mode: Int, key: Key, params: AlgorithmParameters?, random: SecureRandom?) = real.init(
        mode, key, params)
    override fun engineSetMode(mode: String) = Unit
    override fun engineSetPadding(padding: String) = Unit
    override fun engineGetBlockSize() = real.blockSize
    override fun engineGetOutputSize(size: Int) = real.getOutputSize(size)
    override fun engineGetIV(): ByteArray? = real.iv
    override fun engineGetParameters(): AlgorithmParameters? = real.parameters
}

private class ShortProvider : Provider("ShortAnswers", 1.0, "a failing key store") {
    init { put("Cipher.$GCM", ShortAnswer::class.java.name) }
}

/** Dot's witness FD-02: an answer that is too short says nothing about the record, which stays where it is. */
class ShortKeyStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val older = """{"value":"older"}"""
    private val newest = """{"value":"newest"}"""
    private val name = "projects.json"
    private val file get() = File(tmp.root, name)

    @Before fun setup() {
        reset()
        DeviceKey.override = { SecretKeySpec(ByteArray(32) { 7 }, "AES") }
        Security.insertProviderAt(ShortProvider(), 1)
        assertEquals("ShortAnswers", Cipher.getInstance(GCM).provider.name)
    }

    @After fun cleanup() { Security.removeProvider("ShortAnswers"); reset(); DeviceKey.override = null }
    private fun reset() {
        gives = Int.MAX_VALUE
        SecureJson.vault = null; SecureJson.setAside = null; SecureJson.recovered = null; SecureJson.acknowledgedAt = 0
    }

    private fun refusedThenBack(kept: () -> List<ByteArray>) {
        SecureJson.write(file, older)
        SecureJson.write(file, newest)
        val before = kept()
        gives = 3
        assertThrows(KeyRefused::class.java) { SecureJson.text(file) }
        assertThrows(SecureJson.Damaged::class.java) { SecureJson.write(file, older) }
        val after = kept()
        assertEquals(before.size, after.size)
        before.zip(after).forEach { (a, b) -> assertArrayEquals(a, b) }
        assertNull(SecureJson.setAside)
        assertNull(SecureJson.recovered)
        gives = Int.MAX_VALUE
        assertEquals(newest, SecureJson.text(file))
        assertNull(SecureJson.recovered)
    }

    @Test fun nothingMovesInTheVault() {
        val vault = InMemoryVault(tmp.root)
        SecureJson.vault = vault
        refusedThenBack { vault.load(name)!!.let { listOf(it.body, it.prev!!) } }
        assertNull(vault.lastAsideAt(name))
    }

    @Test fun noFileMoves() = refusedThenBack {
        tmp.root.listFiles()!!.sortedBy { it.name }.flatMap { listOf(it.name.toByteArray(), it.readBytes()) }
            .also { assertEquals(4, it.size) }
    }

    /** The other side of the same line: bytes that were changed are damage, and the previous version answers. */
    @Test fun changedBytesAreStillDamage() {
        SecureJson.write(file, older)
        SecureJson.write(file, newest)
        file.writeBytes(file.readBytes().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() })
        assertEquals(older, SecureJson.text(file))
        assertNotNull(SecureJson.recovered)
    }
}
