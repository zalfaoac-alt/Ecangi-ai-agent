package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class AttachmentViewsTest {
    @Test fun thumbnailsAreDecodedSmall() {
        assertEquals(8, thumbSampleSize(4000, 3000, 480))
        assertEquals(1, thumbSampleSize(300, 200, 480))
        assertEquals(2, thumbSampleSize(1000, 1000, 480))
    }

    @Test fun attachmentNamesCannotLeaveTheDocumentsFolder() {
        assertEquals(File("/data/files/documents/x.jpg"), attachmentFile(File("/data/files"), "../../x.jpg"))
    }

    @Test fun sidewaysPhotosAreTurnedUpright() {
        assertEquals(90, exifDegrees(6)); assertEquals(270, exifDegrees(8)); assertEquals(0, exifDegrees(1))
    }

    @Test fun theChipSaysTheKindAndSizeAndNothingFalseWhenTheFileIsGone() {
        assertEquals("PDF · " + OutputFiles.size(2048), attachmentNote("PDF", 2048))
        assertEquals("PDF", attachmentNote("PDF", 0))
    }
}
