package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ExportLauncherTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun onlyAgentOutputsCanBeExported() {
        val outputs = File(tmp.root, "agent_outputs").apply { mkdirs() }
        val ok = File(outputs, "cv.txt").apply { writeText("x") }
        val other = File(tmp.root, "keys.txt").apply { writeText("x") }
        assertTrue(canExport(ok, tmp.root))
        assertFalse(canExport(other, tmp.root))
        assertFalse(canExport(null, tmp.root))
    }

    @Test fun authoredDocumentsGetTheirOwnMimeTypesButImportedFilesStayPrivate() {
        val documents = File(tmp.root, "documents")
        val authored = File(documents, "created").apply { mkdirs() }
        val word = File(authored, "report.docx").apply { writeText("test") }
        val imported = File(documents, "imported.pdf").apply { writeText("private") }
        assertTrue(canExport(word, tmp.root))
        assertEquals("application/vnd.openxmlformats-officedocument.wordprocessingml.document", outputMime(word))
        assertFalse(canExport(imported, tmp.root))
        assertFalse(canExport(File(authored, "unverified.tmp").apply { writeText("partial") }, tmp.root))
    }

    @Test fun publishedPictureEditsAreShareableWithTheirRealMimeTypeButImportsAreNot() {
        val documents = File(tmp.root, "documents").apply { mkdirs() }
        val authored = File(documents, "created").apply { mkdirs() }
        mapOf("jpg" to "image/jpeg", "png" to "image/png", "webp" to "image/webp").forEach { (extension, mime) ->
            val edited = File(authored, "edit.$extension").apply { writeText("synthetic published picture") }
            val incoming = File(documents, "original.$extension").apply { writeText("synthetic incoming picture") }
            assertTrue("published $extension", canExport(edited, tmp.root))
            assertEquals(mime, outputMime(edited))
            assertFalse("private import", canExport(incoming, tmp.root))
        }
    }

    @Test fun anAliasForTheAuthoredRootCannotAuthorizeExportOfAnotherDirectory() {
        val private = File(tmp.root, "synthetic-memory").apply { mkdirs() }
        File(private, "report.pdf").writeText("synthetic private bytes")
        val documents = File(tmp.root, "documents").apply { mkdirs() }
        val created = File(documents, "created")
        val outputs = File(tmp.root, "agent_outputs")
        java.nio.file.Files.createSymbolicLink(created.toPath(), private.toPath())
        java.nio.file.Files.createSymbolicLink(outputs.toPath(), private.toPath())
        assertFalse(canExport(File(created, "report.pdf"), tmp.root))
        assertFalse(canExport(File(outputs, "report.pdf"), tmp.root))
    }
}
