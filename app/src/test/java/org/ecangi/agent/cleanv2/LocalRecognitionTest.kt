package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class LocalRecognitionTest {
    @Test fun arabicInstalledIsRecognisedWhateverTheRegion() {
        assertTrue(LocalRecognition.hasArabic(listOf("en-US", "ar-SA")))
        assertTrue(LocalRecognition.hasArabic(listOf("AR")))
        assertFalse(LocalRecognition.hasArabic(listOf("en-US", "fr-FR")))
    }
}
