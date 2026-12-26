package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class FilePickerHelperTest {
    @Test fun imageFormatDetection() {
        assertTrue(FilePickerHelper.isImage("photo.JPG"))
        assertTrue(FilePickerHelper.isImage("image.webp"))
        assertFalse(FilePickerHelper.isImage("invoice.pdf"))
        listOf("a.heic", "a.gif", "a.bmp").forEach { assertTrue(it, FilePickerHelper.isImage(it)) }
    }

    @Test fun imageResizeNeverExceeds1600() {
        assertEquals(1600 to 1200, FilePickerHelper.scaledDimensions(4032, 3024))
        assertEquals(800 to 1600, FilePickerHelper.scaledDimensions(2000, 4000))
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

    @Test fun displayNameIsUrlDecoded() {
        assertEquals("My file.pdf", FilePickerHelper.displayName("My%20file.pdf"))
        assertEquals("a+b.pdf", FilePickerHelper.displayName("a+b%20.pdf")?.replace(" ", ""))
        assertEquals("plain name.pdf", FilePickerHelper.displayName("plain name.pdf"))
        assertEquals("100%.pdf", FilePickerHelper.displayName("100%.pdf"))
        assertNull(FilePickerHelper.displayName(null))
    }

    @Test fun attachmentRuleForbidsUnrequestedWebSearch() {
        assertTrue(FilePickerHelper.ATTACHMENT_RULE.contains("attached content only"))
        assertTrue(FilePickerHelper.ATTACHMENT_RULE.contains("do not search the web unless the owner asks"))
    }

    @Test fun aSecondFileWithTheSameNameGetsANewName() {
        val taken = setOf("photo.jpg", "photo-2.jpg")
        assertEquals("photo-3.jpg", FilePickerHelper.freeName("photo.jpg") { it in taken })
        assertEquals("cv.pdf", FilePickerHelper.freeName("cv.pdf") { false })
        assertEquals("notes-2", FilePickerHelper.freeName("notes") { it == "notes" })
    }

    @Test fun onlyOtherAppsContentCanBeImported() {
        assertTrue(FilePickerHelper.importable("content", "com.whatsapp.provider", "org.ignacio.aiagent"))
        assertFalse(FilePickerHelper.importable("file", null, "org.ignacio.aiagent"))
        assertFalse(FilePickerHelper.importable("content", "org.ignacio.aiagent.files", "org.ignacio.aiagent"))
    }
}
