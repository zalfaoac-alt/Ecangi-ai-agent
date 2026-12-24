package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.AEADBadTagException

class BackupEnvelopeTest {
    private val id = KeyWrap.random(16)
    private val key = KeyWrap.newKey()
    private val pass = "the first passphrase"
    private val one = RecoveryCode.create()
    private val two = RecoveryCode.create()
    private fun body(code: String) = checkNotNull(RecoveryCode.normalize(code.toCharArray()))
    private val header = BackupEnvelope.Header(id, listOf(
        KeyWrap.wrap(id, Credential.PASSPHRASE, pass.toCharArray(), key),
        KeyWrap.wrap(id, Credential.CODE_ONE, body(one), key), KeyWrap.wrap(id, Credential.CODE_TWO, body(two), key)))
    private val plain = "ذاكرة Eagle ".repeat(500).toByteArray()
    private val file = BackupEnvelope.seal(key, header, plain)

    @Test fun eachCredentialAloneOpensTheWholeBackup() {
        mapOf(pass to Credential.PASSPHRASE, one to Credential.CODE_ONE, two.lowercase() to Credential.CODE_TWO)
            .forEach { (secret, credential) ->
                val opened = BackupEnvelope.open(secret.toCharArray(), file)
                assertEquals(credential, opened.credential)
                assertArrayEquals(plain, opened.plain)
                assertArrayEquals(plain, MemoryCrypto.openBackup(secret.toCharArray(), file))
            }
        assertTrue(MemoryCrypto.isBackup(file))
        assertFalse(String(file, Charsets.ISO_8859_1).contains("Eagle "))
        assertTrue("compressed before it is sealed", file.size < plain.size)
    }

    @Test fun anythingElseIsRefused() {
        listOf("wrong passphrase", RecoveryCode.create(), one.dropLast(1), "").filter { it.isNotEmpty() }.forEach {
            val e = assertThrows(it, IllegalArgumentException::class.java) {
                BackupEnvelope.open(it.toCharArray(), file)
            }
            assertTrue(e.cause is AEADBadTagException)
        }
    }

    @Test fun aChangedByteAnywhereIsRefusedAndADamagedFileIsNotCalledAWrongSecret() {
        // Header (id, count, a slot), nonce, content and tag.
        listOf(5, 20, 30, 80, 21 + 3 * 81 + 2, file.size / 2, file.size - 1).forEach { at ->
            val bad = file.clone().apply { this[at] = (this[at].toInt() xor 1).toByte() }
            assertTrue("byte $at", runCatching { BackupEnvelope.open(one.toCharArray(), bad) }.isFailure)
        }
        val body = file.clone().apply { this[lastIndex] = (last().toInt() xor 1).toByte() }
        val e = assertThrows(IllegalArgumentException::class.java) { BackupEnvelope.open(one.toCharArray(), body) }
        assertFalse(e.cause is AEADBadTagException)
        listOf(0, 4, 30, 300, file.size - 20).forEach { size ->
            val cut = file.copyOf(size)
            assertTrue("cut at $size", runCatching { BackupEnvelope.open(one.toCharArray(), cut) }.isFailure)
        }
    }

    @Test fun absurdWorkFactorsAreRefusedBeforeAnyWork() {
        val bad = file.clone().apply { this[22] = 0x7F }   // the rounds of the first slot
        assertTrue(runCatching { BackupEnvelope.header(bad) }.isFailure)
    }
}
