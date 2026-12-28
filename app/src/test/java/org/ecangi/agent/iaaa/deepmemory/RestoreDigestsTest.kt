package org.ecangi.agent.iaaa.deepmemory

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.MessageDigest

class RestoreDigestsTest {
    @Test fun differentBoundariesAndNullsCannotHaveTheSameEncodedDigest() {
        val digest = RestoreDigests.current()
        assertNotEquals(digest.hash("alpha\u0001beta", "gamma"), digest.hash("alpha", "beta\u0001gamma"))
        assertNotEquals(digest.hash(null), digest.hash("null"))
        assertNotEquals(digest.hash(1), digest.hash("1"))
        assertEquals(digest.hash(1), digest.hash(1L))
    }

    @Test fun ordinaryLegacyCheckpointIsCompatibleButAmbiguousOneIsNeverCertified() {
        val digest = RestoreDigests.forBaseline(JSONObject())
        val old = MessageDigest.getInstance("SHA-256").digest("key\u0001value\u00011".toByteArray())
            .joinToString("") { "%02x".format(it) }
        assertEquals(old, digest.hash("key", "value", 1L))
        assertThrows(RestoreDigests.AmbiguousLegacy::class.java) {
            digest.hash("key\u0001value", "another", 1L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            RestoreDigests.forBaseline(JSONObject().put(RestoreDigests.VERSION_FIELD, "2"))
        }
    }
}
