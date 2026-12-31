package org.ecangi.agent.iaaa.tools

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test fun aLongTextSaysThatItWasCut() = runBlocking {
        File(tempDir, "long.txt").writeText("ا".repeat(120_000))
        val out = JSONObject(tool.execute(JSONObject().put("filename", "long.txt")))
        assertEquals(100_000, out.getString("text").length)
        assertTrue(out.getString("truncated").contains("120000"))
    }

    @Test fun aLongTextGoesOnWhereItWasCutAndEndsWithoutAnotherOffset() = runBlocking {
        File(tempDir, "long.txt").writeText("ا".repeat(99_999) + "😀" + "ب".repeat(20_000))
        suspend fun read(from: Int) = JSONObject(tool.execute(JSONObject().put("filename",
            "long.txt").put("offset", from)))
        val first = read(0)
        assertEquals("a sign is never cut in two", 99_999, first.getInt("next_offset"))
        val rest = read(first.getInt("next_offset"))
        assertEquals("😀" + "ب".repeat(20_000), rest.getString("text"))
        assertFalse(rest.has("next_offset"))
        assertTrue("the owner hears that the beginning is not in this part",
            rest.getString("truncated").contains("99999"))
        assertEquals("INVALID_WINDOW", read(500_000).getJSONObject("error").getString("code"))
        assertEquals("INVALID_WINDOW",
            JSONObject(tool.execute(JSONObject().put("filename", "long.txt").put("start_page", 2)))
            .getJSONObject("error").getString("code"))
    }

    @Test fun readDocumentRejectsUnsupportedExtension() = runBlocking {
        val f = File(tempDir, "data.xyz")
        f.writeBytes(byteArrayOf(1, 2, 3, 4))
        val out = JSONObject(tool.execute(JSONObject().put("filename", "data.xyz")))
        assertEquals("error", out.getString("status"))
    }

    @Test fun authoredArabicPdfLeafResolvesInsideCreatedFolder() = runBlocking {
        val docs = File(tempDir, "documents").apply { mkdir() }
        val name = "ملاحظاتي.pdf"
        val file = File(docs, "created/$name").apply { parentFile!!.mkdirs(); writeText("fixture") }
        val adapter = object : org.ecangi.agent.iaaa.tools.formats.FileFormatAdapter {
            override fun supports(file: File) = file.extension == "pdf"
            override suspend fun extractText(file: File): String {
                assertEquals(File(docs, "created/$name").canonicalFile, file)
                return "تجربة الحفظ"
            }
        }
        val reader = ReadDocumentNativeTool(docs, listOf(adapter))
        val out = JSONObject(reader.execute(JSONObject().put("filename", name)))
        assertEquals("ok", out.getString("status"))
        assertEquals("تجربة الحفظ", out.getString("text"))
        assertEquals("ok", JSONObject(reader.execute(JSONObject().put("filename", "created/$name"))).getString(
            "status"))
        assertTrue(file.isFile)
    }

    @Test fun authoredPdfInSavedOutputFolderCanBeReadAndAmbiguousLeafIsNotGuessed() = runBlocking {
        val docs = File(tempDir, "documents").apply { mkdir() }
        val name = "ملاحظاتي.pdf"
        File(tempDir, "agent_outputs/$name").apply { parentFile!!.mkdirs(); writeText("تجربة الحفظ") }
        val adapter = object : org.ecangi.agent.iaaa.tools.formats.FileFormatAdapter {
            override fun supports(file: File) = file.extension == "pdf"
            override suspend fun extractText(file: File) = file.readText()
        }
        val reader = ReadDocumentNativeTool(docs, listOf(adapter))
        val args = JSONObject().put("filename", name)
        assertEquals("تجربة الحفظ", JSONObject(reader.execute(args)).getString("text"))
        File(docs, "created/$name").apply { parentFile!!.mkdirs(); writeText("different") }
        val conflict = JSONObject(reader.execute(args))
        assertEquals("error", conflict.getString("status"))
        assertEquals("AMBIGUOUS_FILENAME", conflict.getJSONObject("error").getString("code"))
    }

    @Test fun missingDocumentReturnsNativeErrorCodeAndExplanation() = runBlocking {
        val out = JSONObject(tool.execute(JSONObject().put("filename", "ملاحظاتي.pdf")))
        assertEquals("FILE_NOT_FOUND", out.getJSONObject("error").getString("code"))
        assertTrue(out.getJSONObject("error").getString("message").contains("ملاحظاتي.pdf"))
        assertEquals(out.getString("reason"), out.getJSONObject("error").getString("message"))
    }

    /** ATT-25: a file of another project's chat is not opened, and none of its words come out. */
    @Test fun aFileOfAnotherProjectIsNotOpened() = runBlocking {
        File(tempDir, "rent.txt").writeText("private words")
        val guarded = ReadDocumentNativeTool(baseDir = tempDir, permitted = { it != "rent.txt" })
        val out = guarded.execute(JSONObject().put("filename", "rent.txt"))
        assertEquals("error", JSONObject(out).getString("status"))
        assertFalse(out.contains("private words"))
    }

    @Test fun authoredReadPermissionUsesTheResolvedFolderAsWellAsName() = runBlocking {
        val docs = File(tempDir, "documents").apply { mkdirs() }
        File(docs, "created").apply { mkdirs() }.resolve("report.txt").writeText("permitted document")
        File(tempDir, "agent_outputs").apply { mkdirs() }.resolve("report.txt").writeText("synthetic private output")
        val checked = mutableListOf<String>()
        val reader = ReadDocumentNativeTool(docs, permitted = { checked += it; it == "created/report.txt" })
        val allowed = JSONObject(reader.execute(JSONObject().put("filename", "created/report.txt")))
        assertEquals("permitted document", allowed.getString("text"))
        val refused = reader.execute(JSONObject().put("filename", "agent_outputs/report.txt"))
        assertEquals("FILE_OF_ANOTHER_PROJECT", JSONObject(refused).getJSONObject("error").getString("code"))
        assertFalse(refused.contains("synthetic private output"))
        assertEquals(listOf("created/report.txt", "agent_outputs/report.txt"), checked)
    }

    @Test fun aliasedDocumentRootCannotReadAnUnrelatedPrivateFolder() = runBlocking {
        val private = File(tempDir, "synthetic-private").apply { mkdirs() }
        File(private, "report.txt").writeText("SYNTHETIC_PRIVATE_ONLY")
        val alias = File(tempDir, "documents")
        java.nio.file.Files.createSymbolicLink(alias.toPath(), private.toPath())
        val response = ReadDocumentNativeTool(alias).execute(JSONObject().put("filename", "report.txt"))
        assertEquals("error", JSONObject(response).getString("status"))
        assertFalse(response.contains("SYNTHETIC_PRIVATE_ONLY"))
    }
}
