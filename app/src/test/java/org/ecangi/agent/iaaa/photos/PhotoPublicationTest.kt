package org.ecangi.agent.iaaa.photos

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

class PhotoPublicationTest {
    @Test fun exactByteCountAndDigestAreBothRequired() {
        val expected = MessageDigest.getInstance("SHA-256").digest(byteArrayOf(1, 2, 3))
        val changed = MessageDigest.getInstance("SHA-256").digest(byteArrayOf(1, 2, 4))
        assertTrue(PhotoPublication.sameContent(3, expected, 3, expected.copyOf()))
        assertFalse(PhotoPublication.sameContent(3, expected, 2, expected))
        assertFalse(PhotoPublication.sameContent(3, expected, 3, changed))
    }
}
