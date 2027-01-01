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
        assertEquals("PDF", OutputFiles.label("ملاحظاتي.pdf"))
        assertEquals("Word", OutputFiles.label("ملاحظات.docx"))
        assertEquals("Excel", OutputFiles.label("budget.XLSX"))
        assertEquals("PowerPoint", OutputFiles.label("talk.pptx"))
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

    @Test fun sameNamedAuthoredFilesNeverResolveToTheWrongBytes() {
        val created = DocumentFiles.directory(tmp.root).apply { mkdirs() }
        val outputs = File(tmp.root, "agent_outputs").apply { mkdirs() }
        val doc = File(created, "report.pdf").apply { writeText("document A") }
        val saved = File(outputs, "report.pdf").apply { writeText("tool output B") }
        assertNull("unqualified historic reference is ambiguous", OutputFiles.locate(tmp.root, "report.pdf"))
        assertEquals(doc, OutputFiles.locate(tmp.root, "created/report.pdf"))
        assertEquals(saved, OutputFiles.locate(tmp.root, "agent_outputs/report.pdf"))
        assertEquals("created/report.pdf", OutputFiles.reference(tmp.root, doc))
        assertEquals("agent_outputs/report.pdf", OutputFiles.reference(tmp.root, saved))
        assertNull(OutputFiles.locate(tmp.root, "created/../report.pdf"))
    }
}
