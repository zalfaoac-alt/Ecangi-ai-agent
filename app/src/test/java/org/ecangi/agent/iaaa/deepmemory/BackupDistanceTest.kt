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
        assertFalse("a file manager answers like a cloud", BackupDistance.away("org.example.files", "acc=1;doc=2"))
    }

    @Test fun oneFolderOrOneInsideTheOtherIsOnePlace() {
        fun together(a: String, b: String) = BackupDistance.together(setOf("s|$a"), setOf("s|$b"))
        assertTrue(together("primary:Eagle", "primary:Eagle"))
        assertTrue(together("primary:Eagle", "primary:Eagle/Copies"))
        assertTrue(together("primary:", "primary:Eagle"))
        assertFalse(together("primary:Eagle", "primary:Eagle2"))
        assertFalse(BackupDistance.together(emptySet(), setOf("s|primary:Eagle")))
    }
}
