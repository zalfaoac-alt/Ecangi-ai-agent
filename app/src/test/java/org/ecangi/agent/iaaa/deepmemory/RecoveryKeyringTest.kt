package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryKeyringTest {
    private class Memory(private val old: Pair<ByteArray, ByteArray>? = null) : RecoveryKeyring.Saved {
        var text: String? = null
        override fun read() = text
        override fun write(text: String) = true.also { this.text = text }
        override fun earlier() = old
    }

    private val phone = KeyWrap.newKey()
    private val saved = Memory()
    private val ring = RecoveryKeyring(saved) { phone }
    private fun RecoveryKeyring.State.seal() = BackupEnvelope.seal(key, header, "memory".toByteArray())
    private fun opens(secret: String, file: ByteArray) =
        runCatching { BackupEnvelope.open(secret.toCharArray(), file).credential }.getOrNull()

    @Test fun aForgottenPassphraseIsReplacedWithoutItAndNothingOldIsLost() {
        val code = RecoveryCode.create()
        assertTrue(ring.set(Credential.PASSPHRASE, "forgotten one".toCharArray()))
        assertTrue(ring.set(Credential.CODE_ONE, code.toCharArray()))
        val before = checkNotNull(ring.state())
        val oldFile = before.seal()
        assertTrue(ring.set(Credential.PASSPHRASE, "a new one".toCharArray()))   // the old one is not asked for
        val after = checkNotNull(ring.state())
        // The old key opened files for whoever knew the old passphrase, so new files get a new key and new names.
        assertFalse(before.key.encoded.contentEquals(after.key.encoded))
        assertFalse(before.header.id.contentEquals(after.header.id))
        assertArrayEquals(before.key.encoded,
            after.earlier.getValue(MemoryBackupSlots.namespace(before.header.id)).encoded)
        val newFile = after.seal()
        assertEquals(Credential.PASSPHRASE, opens("a new one", newFile))
        assertNull("the replaced passphrase no longer opens new copies", opens("forgotten one", newFile))
        assertEquals(Credential.CODE_ONE, opens(code, newFile))
        assertEquals("older copies stay usable", Credential.CODE_ONE, opens(code, oldFile))
    }

    @Test fun theSinglePassphraseOfEarlierVersionsGoesOnWorkingWithoutBeingTypedAgain() {
        val salt = MemoryCrypto.newSalt()
        val derived = MemoryCrypto.passphraseKey("earlier passphrase".toCharArray(), salt)
        val upgraded = RecoveryKeyring(Memory(MemoryCrypto.seal(phone, derived.encoded) to salt)) { phone }
        val state = checkNotNull(upgraded.state())
        assertEquals(setOf(Credential.PASSPHRASE), state.credentials)
        assertTrue("never called checked before he typed it", state.verified.isEmpty())
        assertEquals(Credential.PASSPHRASE, opens("earlier passphrase", state.seal()))
        assertArrayEquals(state.key.encoded, upgraded.state()?.key?.encoded)
    }

    @Test fun checkedMeansCheckedAndAReplacementStartsUnchecked() {
        assertFalse(ring.markVerified(Credential.CODE_ONE, 5))
        ring.set(Credential.CODE_ONE, RecoveryCode.create().toCharArray())
        assertTrue(ring.markVerified(Credential.CODE_ONE, 5))
        assertFalse(ring.markVerified(Credential.CODE_TWO, 5))
        assertEquals(mapOf(Credential.CODE_ONE to 5L), ring.state()?.verifiedAt)
        ring.set(Credential.CODE_ONE, RecoveryCode.create().toCharArray())
        assertTrue(ring.state()?.verified.orEmpty().isEmpty())
    }

    @Test fun theSettingsHoldNoSecretAndNoUsableKey() {
        val code = RecoveryCode.create()
        ring.set(Credential.PASSPHRASE, "a plain passphrase".toCharArray())
        ring.set(Credential.CODE_ONE, code.toCharArray())
        val text = checkNotNull(saved.text)
        val key = java.util.Base64.getEncoder().encodeToString(checkNotNull(ring.state()).key.encoded)
        listOf("a plain passphrase", code, String(checkNotNull(RecoveryCode.normalize(code.toCharArray()))), key)
            .forEach { assertFalse(text.contains(it)) }
        assertTrue(runCatching { RecoveryKeyring(saved) { KeyWrap.newKey() }.state() }.isFailure)
    }

    @Test fun withoutThePhonesKeyNothingIsReadOrReplaced() {
        ring.set(Credential.PASSPHRASE, "a passphrase".toCharArray())
        val before = saved.text
        val locked = RecoveryKeyring(saved) { null }
        assertNull(locked.state())
        assertTrue("known as enrolled, so it is reported as unreadable and not as never set up", locked.enrolled())
        assertFalse(locked.set(Credential.PASSPHRASE, "another one".toCharArray()))
        assertEquals(before, saved.text)
    }

    @Test fun aNewPhoneTakesOverTheCredentialsButNeverReplacesItsOwn() {
        val code = RecoveryCode.create()
        ring.set(Credential.PASSPHRASE, "a passphrase".toCharArray())
        ring.set(Credential.CODE_ONE, code.toCharArray())
        val opened = BackupEnvelope.open(code.toCharArray(), checkNotNull(ring.state()).seal())
        val fresh = RecoveryKeyring(Memory()) { KEY_TWO }
        assertTrue(fresh.adopt(opened, 9))
        assertEquals(mapOf(Credential.CODE_ONE to 9L), fresh.state()?.verifiedAt)
        assertEquals(Credential.PASSPHRASE, opens("a passphrase", checkNotNull(fresh.state()).seal()))
        assertFalse(fresh.adopt(opened, 10))
        assertNotNull(fresh.state())
    }

    /** On a new phone Eagle knows only the credential he typed; the key changes once it knows the others. */
    @Test fun aReplacementOnANewPhoneChangesTheKeyAsSoonAsTheOtherCredentialsAreKnown() {
        val lost = RecoveryCode.create()
        val kept = RecoveryCode.create()
        ring.set(Credential.CODE_ONE, lost.toCharArray())
        ring.set(Credential.CODE_TWO, kept.toCharArray())
        val copy = checkNotNull(ring.state()).seal()
        val fresh = RecoveryKeyring(Memory()) { KEY_TWO }
        assertTrue(fresh.adopt(BackupEnvelope.open(lost.toCharArray(), copy), 1))
        val old = checkNotNull(fresh.state()).key
        assertTrue(fresh.set(Credential.CODE_ONE, RecoveryCode.create().toCharArray()))
        val waiting = checkNotNull(fresh.state())
        assertTrue("the second code still opens new copies", waiting.stale)
        assertEquals(Credential.CODE_TWO, opens(kept, waiting.seal()))
        val proof = BackupEnvelope.open(kept.toCharArray(), waiting.seal())
        assertTrue(fresh.markVerified(Credential.CODE_TWO, 2, proof))
        val done = checkNotNull(fresh.state())
        assertFalse(done.stale)
        assertTrue(runCatching { BackupEnvelope.openWithKey(old, done.seal()) }.isFailure)
        assertEquals(Credential.CODE_TWO, opens(kept, done.seal()))
        assertNull(opens(lost, done.seal()))
    }

    private companion object { val KEY_TWO = KeyWrap.newKey() }
}
