package org.ecangi.agent.media

import org.junit.Assert.*
import org.junit.Test

class MediaStorageIntentTest {
    @Test fun intentionalMediaCleanupOpensReview() {
        assertTrue(MediaStorageIntent.isOwnerReviewRequest("نظف الصور الكبيرة على الهاتف"))
        assertTrue(MediaStorageIntent.isOwnerReviewRequest("review large videos"))
    }
    @Test fun genericOrSafTasksDoNotOpenMediaReview() {
        assertFalse(MediaStorageIntent.isOwnerReviewRequest("delete my documents"))
        assertFalse(MediaStorageIntent.isOwnerReviewRequest("inspect my spreadsheets"))
    }
}
