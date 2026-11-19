package org.ecangi.agent.media

import org.junit.Assert.*
import org.junit.Test

class DuplicatePhotoIntentTest {
    @Test fun acceptsExplicitArabicOwnerCleanup() {
        assertTrue(DuplicatePhotoIntent.isOwnerCleanupRequest("احذف الصور المكررة على هاتفي"))
        assertTrue(DuplicatePhotoIntent.isOwnerCleanupRequest("delete identical photos"))
    }
    @Test fun refusesReadOnlyAndNonPhotoInstructions() {
        assertFalse(DuplicatePhotoIntent.isOwnerCleanupRequest("افحص الصور المكررة"))
        assertFalse(DuplicatePhotoIntent.isOwnerCleanupRequest("احذف المستندات"))
        assertFalse(DuplicatePhotoIntent.isOwnerCleanupRequest("رتب ملفاتي"))
    }
}
