package org.ecangi.agent.cleanv2

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class FilePickerHelperTest {
    @Test fun imageFormatDetection() {
        assertTrue(FilePickerHelper.isImage("photo.JPG"))
        assertTrue(FilePickerHelper.isImage("image.webp"))
        assertFalse(FilePickerHelper.isImage("invoice.pdf"))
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

    @Test fun ignoredAndWrongAttachmentsNeverEnterTheReaders() = runBlocking {
        val cases = listOf(
            "Explain PDF. Ignore the attached file." to "private.pdf",
            "اقرأ الملف المطلوب، ما تستعمل المرفق." to "photo.png",
            "Ne lis pas la pièce jointe." to "minutes.pdf",
            "Summarize the budget, not the annual report." to "annual-report.pdf",
            "Read «Budget June.xlsx» only." to "other.xlsx",
            "2ra notes.txt bas; ma testa3mil lsoura l merfa2a badalo." to "image.png"
        )
        for ((question, name) in cases)
            assertEquals(question, FilePickerHelper.prepareSelected(question, name) { _, _ -> error("attachment opened") })
    }

    @Test fun fullLocalOrUploadProhibitionNeverEntersFileOrCloudReaders() = runBlocking {
        for (question in listOf("Do not upload this attachment.", "Read it locally only.", "Analyse hors ligne.", "اقرأ المرفق محليًا فقط.")) {
            val failure = runCatching {
                FilePickerHelper.prepareSelected(question, "private.pdf") { _, _ -> error("attachment opened") }
            }.exceptionOrNull()
            assertTrue(question, failure is IllegalArgumentException)
        }
    }

    @Test fun embeddedTextRemainsReadableWithoutCloudOcr() = runBlocking {
        for (question in listOf("Read the PDF using embedded text only.", "Extrais le texte intégré uniquement.",
            "استخرج النص المضمّن فقط.", "2ra l PDF. Ma testa3mil OCR 3al cloud.")) {
            assertEquals(question, "read-locally", FilePickerHelper.prepareSelected(question, "scan.pdf") { path, allowOcr ->
                assertEquals("scan.pdf", path)
                assertFalse(allowOcr)
                "read-locally"
            })
        }
        val failure = runCatching {
            FilePickerHelper.prepareSelected("No cloud OCR.", "photo.png") { _, _ -> error("image sent") }
        }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
    }

    @Test fun quotedProhibitionsAndSearchOnlyConstraintsDoNotChangePermission() = runBlocking {
        for (question in listOf("Read the attached image; do not search the web.",
            "Translate « do not upload » from the attached document.", "Read «Budget June.xlsx» only.")) {
            val name = if (question.contains("xlsx")) "Budget June.xlsx" else "material.pdf"
            assertEquals(question, "normal", FilePickerHelper.prepareSelected(question, name) { _, allowOcr ->
                assertTrue(allowOcr)
                "normal"
            })
        }
    }

}
