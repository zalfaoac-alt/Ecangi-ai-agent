package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class FilePickerHelperTest {
    @Test fun imageFormatDetection() {
        assertTrue(FilePickerHelper.isImage("photo.JPG"))
        assertTrue(FilePickerHelper.isImage("image.webp"))
        assertFalse(FilePickerHelper.isImage("invoice.pdf"))
    }

    @Test fun imageResizeNeverExceeds1024() {
        assertEquals(1024 to 768, FilePickerHelper.scaledDimensions(4032, 3024))
        assertEquals(512 to 1024, FilePickerHelper.scaledDimensions(2000, 4000))
        assertEquals(320 to 240, FilePickerHelper.scaledDimensions(320, 240))
    }

    @Test fun geminiResponseTextCanBeParsedWithoutAndroidRuntime() {
        val response = """{"candidates":[{"content":{"parts":[{"text":"A tree"},{"text":" and a car"}]}}]}"""
        assertEquals("A tree\nand a car", FilePickerHelper.visionTextFromResponse(response))
    }

    @Test fun safeFilenameRejectsTraversalAndKeepsValidNames() {
        assertEquals("report.pdf", FilePickerHelper.safeFileName(" report.pdf "))
        assertEquals("مستند.md", FilePickerHelper.safeFileName("مستند.md"))
        assertNull(FilePickerHelper.safeFileName("../secret.txt"))
        assertNull(FilePickerHelper.safeFileName("/etc/passwd"))
        assertNull(FilePickerHelper.safeFileName("folder\\file.txt"))
        assertNull(FilePickerHelper.safeFileName(""))
    }
}
