package org.ecangi.agent.iaaa.tools

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import org.ecangi.agent.iaaa.tools.formats.PdfFormatAdapter

class ReadDocumentNativeToolTest {
    private lateinit var tempDir: File
    private lateinit var tool: ReadDocumentNativeTool

    @Before fun setup() {
        tempDir = createTempDir(prefix = "docdir")
        tool = ReadDocumentNativeTool(baseDir = tempDir)
    }
    @After fun teardown() { tempDir.deleteRecursively() }

    @Test fun definitionIsCorrect() {
        assertEquals("read_document", tool.definition.name)
        assertTrue(tool.definition.description.contains("txt"))
    }

    @Test fun readsTxtFile() = runBlocking {
        val f = File(tempDir, "hello.txt")
        f.writeText("مرحباً بالعالم")
        val out = JSONObject(tool.execute(JSONObject().put("filename", "hello.txt")))
        assertEquals("ok", out.getString("status"))
        assertEquals("مرحباً بالعالم", out.getString("text"))
        assertEquals("txt", out.getString("format"))
    }

    @Test fun readsJsonFile() = runBlocking {
        val f = File(tempDir, "config.json")
        f.writeText("""{"k":"v"}""")
        val out = JSONObject(tool.execute(JSONObject().put("filename", "config.json")))
        assertEquals("ok", out.getString("status"))
    }

    @Test fun missingFilenameReturnsError() = runBlocking {
        val out = JSONObject(tool.execute(JSONObject()))
        assertEquals("error", out.getString("status"))
    }

    @Test fun pathTraversalIsBlocked() = runBlocking {
        val out = JSONObject(tool.execute(JSONObject().put("filename", "../secret.txt")))
        assertEquals("error", out.getString("status"))
    }

    @Test fun absolutePathIsBlocked() = runBlocking {
        val out = JSONObject(tool.execute(JSONObject().put("filename", "/etc/passwd")))
        assertEquals("error", out.getString("status"))
    }

    @Test fun missingFileReturnsError() = runBlocking {
        val out = JSONObject(tool.execute(JSONObject().put("filename", "nonexistent.txt")))
        assertEquals("error", out.getString("status"))
    }

    @Test fun unsupportedFormatReturnsError() = runBlocking {
        val f = File(tempDir, "binary.xyz")
        f.writeBytes(byteArrayOf(0, 1, 2, 3))
        val out = JSONObject(tool.execute(JSONObject().put("filename", "binary.xyz")))
        assertEquals("error", out.getString("status"))
    }

    @Test fun pdfAdapterSupportsPdfExtension() {
        val adapter = PdfFormatAdapter()
        val tempFile = File(tempDir, "sample.pdf")
        tempFile.writeBytes(byteArrayOf(0x25, 0x50, 0x44, 0x46))  // "%PDF"
        assertTrue(adapter.supports(tempFile))
    }

    @Test fun pdfAdapterRejectsNonPdf() {
        val adapter = PdfFormatAdapter()
        val tempFile = File(tempDir, "sample.txt")
        tempFile.writeText("not a pdf")
        assertFalse(adapter.supports(tempFile))
    }

    @Test fun readDocumentRejectsUnsupportedExtension() = runBlocking {
        val f = File(tempDir, "data.xyz")
        f.writeBytes(byteArrayOf(1, 2, 3, 4))
        val out = JSONObject(tool.execute(JSONObject().put("filename", "data.xyz")))
        assertEquals("error", out.getString("status"))
    }
    @Test fun boundedReadCanContinueWithoutMisreportingFullCoverage() = kotlinx.coroutines.runBlocking {
        val original = "بداية ✨ " + "abcdefghij".repeat(30)
        java.io.File(tempDir, "window.txt").writeText(original)
        val args = org.json.JSONObject().put("filename", "window.txt").put("max_chars", 37)
        val first = org.json.JSONObject(tool.execute(args))
        val scope = first.getJSONObject("coverage")
        assertEquals(original.length, scope.getInt("total_chars"))
        assertEquals("not_applicable", scope.getString("ocr_status"))
        assertTrue(scope.getBoolean("response_truncated"))
        assertFalse(scope.getBoolean("complete_document"))
        assertEquals(37, scope.getInt("next_offset"))
        val second = org.json.JSONObject(tool.execute(args.put("offset", scope.getInt("next_offset"))))
        assertEquals(original.take(74), first.getString("text") + second.getString("text"))
    }

    @Test fun anOfficeExtractionCeilingNeverClaimsAKnownTotal() = kotlinx.coroutines.runBlocking {
        val archive = java.io.File(tempDir, "large.docx")
        java.util.zip.ZipOutputStream(archive.outputStream()).use {
            it.putNextEntry(java.util.zip.ZipEntry("word/document.xml"))
            it.write(("<w:p><w:t>" + "x".repeat(201_000) + "</w:t></w:p>").toByteArray())
            it.closeEntry()
        }
        val result = org.json.JSONObject(tool.execute(org.json.JSONObject().put("filename", archive.name)))
        val coverage = result.getJSONObject("coverage")
        assertEquals(200_000, coverage.getInt("adapter_char_limit"))
        assertEquals(100_000, coverage.getInt("returned_chars"))
        assertTrue(coverage.getBoolean("adapter_truncated"))
        assertTrue(coverage.isNull("total_chars"))
        val tail = org.json.JSONObject(tool.execute(org.json.JSONObject().put("filename", archive.name).put("offset", 100_000)))
            .getJSONObject("coverage")
        assertFalse(tail.getBoolean("complete_document"))
        assertTrue(tail.getString("continue").contains("Split"))
    }
}
