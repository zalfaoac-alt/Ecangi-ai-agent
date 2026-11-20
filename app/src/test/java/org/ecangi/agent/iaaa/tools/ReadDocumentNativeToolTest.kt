package org.ecangi.agent.iaaa.tools

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font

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
    @Test fun readsPdfFile() = runBlocking {
        val pdfFile = File(tempDir, "test.pdf")
        PDDocument().use { doc ->
            val page = PDPage()
            doc.addPage(page)
            val cs = PDPageContentStream(doc, page)
            cs.beginText()
            cs.setFont(PDType1Font.HELVETICA, 12f)
            cs.newLineAtOffset(100f, 700f)
            cs.showText("Hello PDF World")
            cs.endText()
            cs.close()
            doc.save(pdfFile)
        }
        val out = JSONObject(tool.execute(JSONObject().put("filename", "test.pdf")))
        assertEquals("ok", out.getString("status"))
        assertTrue(out.getString("text").contains("Hello PDF World"))
    }
}
