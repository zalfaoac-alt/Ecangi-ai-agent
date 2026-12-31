package org.ecangi.agent.iaaa.documents

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneFolderSourceTest {
    @Test fun requiresTheDeviceStorageProviderAndAnExplicitTree() {
        val local = "com.android.externalstorage.documents"
        assertTrue(PhoneFolderSource.accepts("content", local, true))
        assertFalse(PhoneFolderSource.accepts("content", local, false))
        assertFalse(PhoneFolderSource.accepts("content", "com.google.android.apps.docs.storage", true))
        assertFalse(PhoneFolderSource.accepts("file", local, true))
        assertFalse(PhoneFolderSource.accepts("content", null, true))
    }
}
