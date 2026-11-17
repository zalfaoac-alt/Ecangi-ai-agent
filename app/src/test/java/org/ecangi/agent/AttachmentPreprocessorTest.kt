package org.ecangi.agent

import org.junit.Assert.assertEquals
import org.junit.Test

class AttachmentPreprocessorTest {
    @Test fun smallImageNeedsNoSubsampling() {
        assertEquals(1, AttachmentPreprocessor.sampleSize(800, 600, 1600))
    }

    @Test fun largeImageUsesPowerOfTwoSampling() {
        assertEquals(4, AttachmentPreprocessor.sampleSize(6000, 4000, 1600))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidDimensions() {
        AttachmentPreprocessor.sampleSize(0, 100, 1600)
    }
}
