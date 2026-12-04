package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class VisionImageTest {
    @Test fun distinguishesSupportedNamesAndUnsupportedImageExtensions() {
        assertTrue(VisionImage.supportedName("photo.JPEG"))
        assertTrue(VisionImage.looksLikeImage("photo.heic"))
        assertFalse(VisionImage.supportedName("photo.heic"))
        assertFalse(VisionImage.looksLikeImage("photo.xlsx"))
    }

    @Test fun usesOverflowSafeLimitsBeforeBitmapAllocation() {
        assertEquals(2, VisionImage.sample(4032, 3024))
        assertEquals(1, VisionImage.sample(1600, 900))
        assertEquals(ImageAnalysisIssue.Reason.TOO_LARGE,
            assertThrows(ImageAnalysisIssue::class.java) { VisionImage.sample(Int.MAX_VALUE, 10) }.reason)
        assertEquals(ImageAnalysisIssue.Reason.TOO_LARGE,
            assertThrows(ImageAnalysisIssue::class.java) { VisionImage.sample(30_000, 30_000) }.reason)
        assertEquals(ImageAnalysisIssue.Reason.CORRUPT,
            assertThrows(ImageAnalysisIssue::class.java) { VisionImage.sample(-1, 1) }.reason)
    }
}
