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

    /** A new phone that knows only [typed] of two codes: the state after a restore. */
    private fun adopted(typed: String, copy: ByteArray, memory: Memory = Memory()) =
        RecoveryKeyring(memory) { KEY_TWO }.also {
            assertTrue(it.adopt(BackupEnvelope.open(typed.toCharArray(), copy), 1))
        }

    /**
     * K1 (Dot's audit): on a new phone Eagle knows only the credential he typed. A replacement changes the key at
     * once all the same; the other code opens the copies from before and, typed once, the new ones too.
     */
    @Test fun aReplacementOnANewPhoneChangesTheKeyAtOnceAndTheOtherCodeJoinsWhenTyped() {
        val lost = RecoveryCode.create()
        val kept = RecoveryCode.create()
        ring.set(Credential.CODE_ONE, lost.toCharArray())
        ring.set(Credential.CODE_TWO, kept.toCharArray())
        val copy = checkNotNull(ring.state()).seal()
        val fresh = adopted(lost, copy)
        val old = checkNotNull(fresh.state()).key
        val replacement = RecoveryCode.create()
        assertTrue(fresh.set(Credential.CODE_ONE, replacement.toCharArray()))
        val pending = checkNotNull(fresh.state())
        val first = pending.seal()
        assertTrue("the old key opens nothing new", runCatching { BackupEnvelope.openWithKey(old, first) }.isFailure)
        assertNull(opens(lost, first))
        assertEquals(Credential.CODE_ONE, opens(replacement, first))
        assertEquals(listOf(Credential.CODE_TWO), pending.waiting.map { it.slot.credential })
        assertNull(opens(kept, first))
        assertEquals("nothing from before is lost", Credential.CODE_TWO, opens(kept, copy))
        assertFalse(fresh.rejoin(lost.toCharArray()))
        assertFalse(fresh.rejoin("something else".toCharArray()))
        assertTrue(fresh.rejoin(kept.toCharArray()))
        val done = checkNotNull(fresh.state())
        assertTrue(done.waiting.isEmpty())
        assertEquals(Credential.CODE_TWO, opens(kept, done.seal()))
        assertEquals(Credential.CODE_ONE, opens(replacement, done.seal()))
        assertNull(opens(lost, done.seal()))
        assertFalse("typed, but not proven on a copy yet", Credential.CODE_TWO in done.verified)
        assertFalse(fresh.rejoin(kept.toCharArray()))
    }

    @Test fun aNewCodeInPlaceOfTheWaitingOneEndsTheWaiting() {
        val lost = RecoveryCode.create()
        ring.set(Credential.CODE_ONE, lost.toCharArray())
        ring.set(Credential.CODE_TWO, RecoveryCode.create().toCharArray())
        val fresh = adopted(lost, checkNotNull(ring.state()).seal())
        fresh.set(Credential.CODE_ONE, RecoveryCode.create().toCharArray())
        val key = checkNotNull(fresh.state()).key.encoded
        val second = RecoveryCode.create()
        assertTrue(fresh.set(Credential.CODE_TWO, second.toCharArray()))
        val state = checkNotNull(fresh.state())
        assertTrue(state.waiting.isEmpty())
        assertArrayEquals("nobody else knew this key", key, state.key.encoded)
        assertEquals(Credential.CODE_TWO, opens(second, state.seal()))
    }

    /** What an earlier build saved while it still went on with the old key. */
    @Test fun aRotationLeftOpenByAnEarlierBuildIsFinishedWhenItIsRead() {
        val lost = RecoveryCode.create()
        val kept = RecoveryCode.create()
        ring.set(Credential.CODE_ONE, lost.toCharArray())
        ring.set(Credential.CODE_TWO, kept.toCharArray())
        val memory = Memory()
        val fresh = adopted(lost, checkNotNull(ring.state()).seal(), memory)
        val old = checkNotNull(fresh.state())
        memory.text = org.json.JSONObject(checkNotNull(memory.text)).put("stale", true).toString()
        val now = checkNotNull(fresh.state())
        assertFalse(old.key.encoded.contentEquals(now.key.encoded))
        assertEquals(listOf(Credential.CODE_TWO), now.waiting.map { it.slot.credential })
        assertArrayEquals("once", now.key.encoded, checkNotNull(fresh.state()).key.encoded)
        assertTrue(fresh.rejoin(kept.toCharArray()))
    }

    private companion object { val KEY_TWO = KeyWrap.newKey() }
}
