package org.ecangi.agent.cleanv2

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.tools.ReadDocumentNativeTool
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.InputStream
import java.nio.charset.Charset
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * REL-04, REL-17: every kind of file at the largest size Eagle takes (20 MB). What is read is bounded, what was left
 * out is said, and the memory taken stays inside what a phone gives one app. Pictures and PDF: LargeFilesDeviceTest.
 */
class LargeFilesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val docs by lazy { File(tmp.root.canonicalFile, "documents").apply { mkdirs() } }
    private val limit = FileIntake.MAX_BYTES.toInt()

    /** Bytes this thread asked for while [work] ran, and its result: the same on every computer, unlike time. */
    private fun <T> taken(work: () -> T): Pair<T, Long> {
        // Found by name: the Android library the tests are compiled against does not have it.
        val counts = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null)
        val taken = Class.forName("com.sun.management.ThreadMXBean").getMethod("getThreadAllocatedBytes",
            Long::class.java)
        fun soFar() = taken.invoke(counts, Thread.currentThread().id) as Long
        val before = soFar()
        return work() to soFar() - before
    }

    private fun read(file: File): Pair<JSONObject, Long> =
        taken { runBlocking { JSONObject(ReadDocumentNativeTool(docs).execute(
        JSONObject().put("filename", file.name))) } }

    private fun text(name: String, charset: Charset = Charsets.UTF_8, line: String): File {
        val one = line.toByteArray(charset)
        return File(docs, name).apply { outputStream().buffered().use { out ->
            repeat(limit / one.size) { out.write(one) } } }
    }

    private fun checked(file: File) {
        assertTrue(file.length() in limit * 9L / 10..limit.toLong())
        val (reply, memory) = read(file)
        assertEquals(reply.toString().take(300), "ok", reply.getString("status"))
        assertTrue("what was left out must be said", reply.has("truncated"))
        assertTrue("${file.name} took ${memory / MB} MB", memory < MOST_MB * MB)
        val (shown, viewing) = taken { runBlocking { openForViewing(file) } }
        assertFalse(file.name, shown.failed)
        assertTrue("viewing ${file.name} took ${viewing / MB} MB", viewing < MOST_MB * MB)
    }

    @Test fun `texts of twenty megabytes`() {
        checked(text("a.txt", line = "سطر من نص طويل جدًا line\n"))
        checked(text("b.md", line = "- بند مع **خط عريض**\n"))
        checked(text("c.json", line = "{\"a\": 1, \"b\": \"قيمة\"}\n"))
    }

    @Test fun `an old Arabic Windows text of twenty megabytes`() =
        checked(text("old.txt", Charset.forName("windows-1256"), "سطر قديم من نص طويل\r\n"))

    @Test fun `tables of twenty megabytes`() = checked(text("t.csv", line = "الاسم,12,\"قيمة, مركبة\",2026-12-26\n"))

    /** Pictures inside make most real documents large; the words are a small part. */
    private fun office(name: String, parts: Map<String, String>): File = File(docs, name).apply {
        ZipOutputStream(outputStream().buffered()).use { zip ->
            parts.forEach { (path, xml) -> zip.putNextEntry(ZipEntry(path)); zip.write(xml.toByteArray());
                zip.closeEntry() }
            zip.putNextEntry(ZipEntry("media/image1.png"))
            zip.write(ByteArray(19 * MB).also { Random(1).nextBytes(it) })
            zip.closeEntry()
        }
    }

    @Test fun `Office files of twenty megabytes`() {
        val paragraph = "<w:p><w:r><w:t>فقرة من مستند كبير</w:t></w:r></w:p>"
        val word = office("w.docx", mapOf("word/document.xml" to
            "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>" +
            paragraph.repeat(20_000) + "</w:body></w:document>"))
        val row = "<row>" + "<c t=\"inlineStr\"><is><t>خلية</t></is></c>".repeat(5) + "</row>"
        val sheet = office("s.xlsx", mapOf("xl/worksheets/sheet1.xml" to
            "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>" +
            row.repeat(20_000) + "</sheetData></worksheet>"))
        for (file in listOf(word, sheet)) checked(file)
    }

    @Test fun `a file that swells far beyond its size is refused and not opened`() {
        val bomb = File(docs, "bomb.docx")
        ZipOutputStream(bomb.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("word/document.xml"))
            val zeros = ByteArray(MB) { ' '.code.toByte() }
            repeat(200) { zip.write(zeros) }
            zip.closeEntry()
        }
        val (reply, memory) = read(bomb)
        assertEquals("error", reply.getString("status"))
        assertTrue("${memory / MB} MB", memory < MOST_MB * MB)
    }

    /** Never held in memory whole; one byte over the limit and nothing stays. */
    private fun endless(size: Long) = object : InputStream() {
        private var left = size
        override fun read(): Int = if (left-- > 0) 'a'.code else -1
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val n = minOf(len.toLong(), left).toInt()
            b.fill('a'.code.toByte(), off, off + n); left -= n
            return n
        }
    }

    @Test fun `receiving takes no more memory for a large file than for a small one`() {
        val target = File(docs, "in.txt")
        val (size, memory) = taken { FileIntake.receive(endless(FileIntake.MAX_BYTES), target) }
        assertEquals(FileIntake.MAX_BYTES, size)
        assertTrue("${memory / MB} MB", memory < 4 * MB)
        val over = File(docs, "over.txt")
        val refused = assertThrows(FileIntake.Refused::class.java) {
            FileIntake.receive(endless(FileIntake.MAX_BYTES + 1), over) }
        assertEquals(FileIntake.Problem.TOO_BIG, refused.problem)
        assertFalse(over.exists())
    }

    private companion object {
        const val MB = 1024 * 1024
        /** All that is asked for, most of it given back at once; far more in one piece would close Eagle on a small
         * phone. */
        const val MOST_MB = 400L
    }
}
