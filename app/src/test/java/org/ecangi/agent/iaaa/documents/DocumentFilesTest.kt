package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.iaaa.documents.DocumentRequestTest.Companion.parseBlocks
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DocumentFilesTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun writer() = DocumentFiles(tmp.root, { file, _, _ -> file.writeText("Invalid PDF"); 2 }, { 2 })

    @Test fun duplicateTitlesUseAnAvailableSuffixWithoutChangingTheFirstFile() {
        val files = writer()
        val request = parseBlocks("md", "../../تقرير")
        val first = files.create(request)
        val second = files.create(request)
        assertEquals("created/تقرير.md", first.file)
        assertEquals("created/تقرير-2.md", second.file)
        val firstFile = File(tmp.root, first.file)
        assertEquals(first.bytes, firstFile.length())
        assertTrue(firstFile.readText().startsWith("# ../../تقرير"))
        assertEquals(firstFile.readText(), File(tmp.root, second.file).readText())
    }

    @Test fun failedVerificationDoesNotPublishOrLeaveAScratchFile() {
        assertThrows(IllegalArgumentException::class.java) { writer().create(parseBlocks("pdf")) }
        assertTrue(File(tmp.root, "created").listFiles().orEmpty().isEmpty())
    }
}
