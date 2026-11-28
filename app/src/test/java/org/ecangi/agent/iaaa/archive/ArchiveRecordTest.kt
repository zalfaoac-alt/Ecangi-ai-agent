package org.ecangi.agent.iaaa.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ArchiveRecordTest {
    @Test fun hashIsTheStandardSha256() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", ArchiveRecord.sha256Hex("abc"))
    }

    @Test fun contentChangeChangesTheHash() {
        val a = ArchiveRecord.create("chat:1", "message", "my car is blue", 1L, 1L, id = "a")
        val b = ArchiveRecord.create("chat:1", "message", "my car is red", 1L, 1L, id = "b")
        assertNotEquals(a.sha256, b.sha256)
    }

    @Test fun correctionKeepsTheEarlierIdAsSupersedes() {
        val fix = ArchiveRecord.create("chat:2", "message", "my car is red", validAt = 5L, recordedAt = 6L, supersedes = "a")
        assertEquals("a", fix.supersedes)
    }

    @Test fun emptyOrUnsourcedRecordsAreRefused() {
        assertThrows(IllegalArgumentException::class.java) { ArchiveRecord.create(" ", "message", "x", 1L, 1L) }
        assertThrows(IllegalArgumentException::class.java) { ArchiveRecord.create("s", "message", "  ", 1L, 1L) }
    }
}
