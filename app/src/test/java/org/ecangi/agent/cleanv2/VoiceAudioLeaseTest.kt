package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class VoiceAudioLeaseTest {
    @Test fun unrelatedOwnerCannotAcquireOrReleaseActiveMicrophone() {
        val owner = Any()
        val other = Any()
        try {
            assertTrue(VoiceAudioLease.acquire(owner))
            assertTrue(VoiceAudioLease.acquire(owner))
            assertFalse(VoiceAudioLease.acquire(other))
            VoiceAudioLease.release(other)
            assertTrue(VoiceAudioLease.occupied)
        } finally {
            VoiceAudioLease.release(owner)
        }
        assertFalse(VoiceAudioLease.occupied)
    }
}
