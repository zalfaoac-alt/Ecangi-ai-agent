package org.ecangi.agent.iaaa.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** The store's pure write policy (the database behaviour is tested on the emulator: androidTest/archive). */
class ArchiveStoreTest {
    @Test fun ordinaryRecordsMayBeStored() {
        assertNull(ArchiveStore.refusal(ArchiveRecord.create("chat:1", "message", "my car is blue", 1L, 1L)))
    }

    @Test fun secretLookingRecordsAreRefusedWithAReason() {
        val reason = ArchiveStore.refusal(ArchiveRecord.create("chat:2", "message", "my password: hunter22", 1L, 1L))
        assertNotNull(reason)
        assertEquals("secret-looking content is never archived", reason)
    }

    @Test fun cardNumbersAndKeysAreRefused() {
        assertNotNull(ArchiveStore.refusal(ArchiveRecord.create("chat:3", "message", "card 4111 1111 1111 1111", 1L, 1L)))
        assertNotNull(ArchiveStore.refusal(ArchiveRecord.create("chat:4", "message", "key sk-abcdefghijklmnop1234", 1L, 1L)))
    }
}
