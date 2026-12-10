package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.documents.DocumentFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class OutputFileCardTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun eachOfficeTypeHasItsOwnBadge() {
        assertEquals("PDF", OutputFiles.kind("ملاحظاتي.pdf").label)
        assertEquals("Word", OutputFiles.kind("ملاحظات.docx").label)
        assertEquals("Excel", OutputFiles.kind("budget.XLSX").label)
        assertEquals("PowerPoint", OutputFiles.kind("talk.pptx").label)
    }

    @Test fun anAuthoredFileIsFoundByItsArabicNameAndNothingOutsideIsReachable() {
        val dir = DocumentFiles.directory(tmp.root).apply { mkdirs() }
        File(dir, "ملاحظاتي.pdf").writeBytes(byteArrayOf(1, 2, 3))
        assertEquals("ملاحظاتي.pdf", OutputFiles.locate(tmp.root, "ملاحظاتي.pdf")?.name)
        assertNull(OutputFiles.locate(tmp.root, "missing.pdf"))
        assertNull(OutputFiles.locate(tmp.root, "../secret.pdf"))
    }

    @Test fun sizesReadNaturally() {
        assertEquals("512 B", OutputFiles.size(512))
        assertEquals("12 KB", OutputFiles.size(12 * 1024L))
        assertEquals("1.5 MB", OutputFiles.size(1_572_864))
    }
}
