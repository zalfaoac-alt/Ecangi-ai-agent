package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KeyWrapTest {
    private val id = ByteArray(16) { 7 }
    private val key = KeyWrap.newKey()

    @Test fun onlyTheRightSecretForTheRightBackupUnwrapsTheKey() {
        val slot = KeyWrap.wrap(id, Credential.CODE_ONE, "right secret".toCharArray(), key)
        assertArrayEquals(key.encoded, KeyWrap.unwrap(id, slot, "right secret".toCharArray())?.encoded)
        assertNull(KeyWrap.unwrap(id, slot, "wrong secret".toCharArray()))
        assertNull(KeyWrap.unwrap(ByteArray(16) { 8 }, slot, "right secret".toCharArray()))
        val moved = KeyWrap.Slot(Credential.CODE_TWO, slot.iterations, slot.salt, slot.wrapped)
        assertNull(KeyWrap.unwrap(id, moved, "right secret".toCharArray()))
    }

    @Test fun theNumbersInTheFileNeverChange() {
        assertEquals(listOf(1, 2, 3), Credential.entries.map { it.code })
        assertEquals(KeyWrap.PASSPHRASE_ROUNDS,
            KeyWrap.wrap(id, Credential.PASSPHRASE, "a passphrase".toCharArray(), key).iterations)
    }
}
