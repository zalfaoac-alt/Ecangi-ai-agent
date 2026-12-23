package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupDistanceTest {
    @Test fun aCopyInThePhonesOwnStorageIsNotCalledSafeFromLosingThePhone() {
        val storage = "com.android.externalstorage.documents"
        assertFalse(BackupDistance.away(storage, "primary:Eagle"))
        assertFalse(BackupDistance.away(storage, "home:Eagle"))
        assertFalse(BackupDistance.away(storage, null))
        assertFalse(BackupDistance.away("com.android.providers.downloads.documents", "msf:12"))
        assertFalse(BackupDistance.away(null, "x"))
        assertTrue(BackupDistance.away(storage, "1A2B-3C4D:Eagle"))
        assertTrue(BackupDistance.away("com.google.android.apps.docs.storage", "acc=1;doc=2"))
    }
}
