package org.ecangi.agent.iaaa

import org.junit.Assert.*
import org.junit.Test

class PhotoMetadataHeuristicsTest {
    @Test fun identicalNameAndSizeProduceSameSignature() {
        assertEquals(
            PhotoMetadataHeuristics.signature("IMG_001.JPG", 1024),
            PhotoMetadataHeuristics.signature("img_001.jpg", 1024)
        )
    }

    @Test fun differentSizesAreNotTreatedAsSameMetadataSignature() {
        assertNotEquals(
            PhotoMetadataHeuristics.signature("image.jpg", 100),
            PhotoMetadataHeuristics.signature("image.jpg", 200)
        )
    }

    @Test fun temporaryNameIsOnlyAHeuristic() {
        assertTrue(PhotoMetadataHeuristics.temporaryName("temp_image.jpg"))
        assertTrue(PhotoMetadataHeuristics.temporaryName("CACHE_01.png"))
        assertFalse(PhotoMetadataHeuristics.temporaryName("family_photo.jpg"))
    }
}
