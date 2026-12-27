package org.ecangi.agent.iaaa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class FileWriteProofTest {
    @Test fun usesSha256OnRawContentAndDistinguishesSameLengthFiles() {
        val abc = "abc".toByteArray(Charsets.UTF_8)
        val abd = "abd".toByteArray(Charsets.UTF_8)
        assertEquals(abc.size, abd.size)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", FileWriteProof.digest(abc))
        assertNotEquals(FileWriteProof.digest(abc), FileWriteProof.digest(abd))
        assertNotEquals(FileWriteProof.digest("صَ".toByteArray(Charsets.UTF_8)),
            FileWriteProof.digest("ص".toByteArray(Charsets.UTF_8)))
    }
}
