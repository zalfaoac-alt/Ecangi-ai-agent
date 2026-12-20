package org.ecangi.agent.iaaa.radar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import javax.crypto.spec.SecretKeySpec

class RadarPersistenceTest {
    private val key = SecretKeySpec(ByteArray(32) { 1 }, "AES")

    @Test fun deviceStateIsEncryptedAndAuthenticated() {
        val state = RadarState(config = RadarConfig("Lebanon", "registered-appname", true, true, true))
        val sealed = RadarSealedState.seal(state, key)
        assertFalse(String(sealed).contains("registered-appname"))
        assertEquals(state, RadarSealedState.open(sealed, key))
        sealed[sealed.lastIndex] = (sealed.last().toInt() xor 1).toByte()
        assertThrows(Exception::class.java) { RadarSealedState.open(sealed, key) }
    }

    @Test fun plaintextOrAnotherDeviceKeyCannotRestoreConsent() {
        val state = RadarState()
        assertThrows(Exception::class.java) {
            RadarSealedState.open(RadarStateCodec.encode(state).toByteArray(), key)
        }
        assertThrows(Exception::class.java) {
            RadarSealedState.open(RadarSealedState.seal(state, key), SecretKeySpec(ByteArray(32) { 2 }, "AES"))
        }
    }
}
