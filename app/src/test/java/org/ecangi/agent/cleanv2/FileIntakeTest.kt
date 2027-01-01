package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.StorageRecovery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CancellationException

class FileIntakeTest {
    @get:Rule val folder = TemporaryFolder()

    private fun refused(name: String, from: InputStream, active: () -> Boolean = { true }): FileIntake.Problem {
        val file = File(folder.root, name)
        val problem = assertThrows(FileIntake.Refused::class.java) { FileIntake.receive(from, file, active) }.problem
        assertFalse("nothing stays behind", file.exists())
        return problem
    }

    @Test fun aGoodFileArrivesWholeWithRealProgress() {
        val body = "%PDF-1.7\n".toByteArray() + ByteArray(20_000)
        val seen = ArrayList<Long>()
        val file = File(folder.root, "a.pdf")
        assertEquals(body.size.toLong(), FileIntake.receive(ByteArrayInputStream(body), file) { seen += it })
        assertTrue(file.readBytes().contentEquals(body))
        assertEquals(body.size.toLong(), seen.last())
        assertEquals(seen.sorted(), seen)
    }

    @Test fun eachRefusalHasItsOwnReason() {
        val program = ByteArrayInputStream("MZ program".toByteArray())
        assertEquals(FileIntake.Problem.NOT_WHAT_IT_SAYS, refused("a.pdf", program))
        val big = object : InputStream() {
            override fun read() = 'a'.code
            override fun read(b: ByteArray, off: Int, len: Int) = len
        }
        assertEquals(FileIntake.Problem.TOO_BIG, refused("a.txt", big))
        assertEquals(FileIntake.Problem.STOPPED, refused("b.txt", big) { false })
        val broken = object : InputStream() { override fun read(): Int = throw IOException("cut") }
        assertEquals(FileIntake.Problem.UNREADABLE, refused("c.txt", broken))
        assertEquals("محتوى الملف a.pdf لا يطابق نوعه، فلم أستلمه",
            speaking("ar") { FileIntake.words(FileIntake.Problem.NOT_WHAT_IT_SAYS, "a.pdf") })
    }

    private fun office(vararg parts: Pair<String, String>) = java.io.ByteArrayOutputStream().also { out ->
        java.util.zip.ZipOutputStream(out).use { zip ->
            parts.forEach { (name, words) ->
                zip.putNextEntry(java.util.zip.ZipEntry(name)); zip.write(words.toByteArray()); zip.closeEntry()
            }
        }
    }.toByteArray()

    @Test fun aBrokenEmptyOrLockedFileIsRefusedForWhatItIs() {
        fun of(name: String, body: ByteArray) = refused(name, ByteArrayInputStream(body))
        val good = office("[Content_Types].xml" to "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
            "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/></Types>",
            "word/document.xml" to "<document xmlns=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"/>",
            "word/media/a.txt" to "x".repeat(3000))
        assertEquals(good.size.toLong(), FileIntake.receive(ByteArrayInputStream(good), File(folder.root, "ok.docx")))
        assertEquals(FileIntake.Problem.DAMAGED, of("cut.docx", good.copyOf(good.size / 2)))
        assertEquals(FileIntake.Problem.DAMAGED, of("table.xlsx", good))
        assertEquals(FileIntake.Problem.DAMAGED, of("hollow.docx", office("word/document.xml" to "rubbish")))
        assertEquals(FileIntake.Problem.DAMAGED, of("cut.zip", good.copyOf(good.size / 2)))
        assertEquals(FileIntake.Problem.EMPTY, of("none.txt", ByteArray(0)))
        val locked = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 1, 2)
        assertEquals(FileIntake.Problem.LOCKED, of("locked.docx", locked))
    }

    @Test fun whatCannotBeTakenIsSaidBeforeAnythingIsCopied() {
        val room = 1_000_000L
        assertEquals(FileIntake.Problem.UNSUPPORTED, FileIntake.refusedBefore("app.apk", 5, room))
        assertEquals(FileIntake.Problem.UNSUPPORTED, FileIntake.refusedBefore("film.mp4", null, room))
        assertEquals(FileIntake.Problem.OLD_OFFICE, FileIntake.refusedBefore("letter.doc", 5, room))
        assertEquals(FileIntake.Problem.TOO_BIG, FileIntake.refusedBefore("a.pdf", FileIntake.MAX_BYTES + 1, room))
        assertEquals(FileIntake.Problem.NO_SPACE, FileIntake.refusedBefore("a.pdf", room + 1, room))
        assertEquals(null, FileIntake.refusedBefore("a.pdf", null, room))
        FileIntake.Problem.entries.forEach { problem ->
            listOf("ar", "en", "fr").forEach { l -> assertTrue(speaking(l) {
                FileIntake.words(problem, "a.b") }.contains("a.b")) }
        }
    }

    @Test fun theBeginningOfAFileMustFitItsName() {
        fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }
        assertTrue(FileIntake.matches("x.JPG", bytes(0xFF, 0xD8, 0xFF)))
        assertTrue(FileIntake.matches("x.docx", "PK\u0003\u0004".toByteArray()))
        assertTrue(FileIntake.matches("x.webp", "RIFF....WEBP".toByteArray()))
        assertTrue(FileIntake.matches("notes.txt", "مرحبا".toByteArray()))
        assertTrue("an unknown kind is left to the reader", FileIntake.matches("x.unknown", bytes(1, 2)))
        assertTrue(FileIntake.matches("x.heic", bytes(0, 0, 0, 24) + "ftypheic".toByteArray()))
        assertTrue(FileIntake.matches("x.gif", "GIF89a".toByteArray()))
        assertTrue(FileIntake.matches("x.ogg", "OggS".toByteArray()))
        assertTrue("UTF-16 says so at its beginning", FileIntake.matches("x.csv", bytes(0xFF, 0xFE, 'a'.code, 0)))
        assertFalse(FileIntake.matches("x.heic", bytes(1, 2)))
        assertFalse(FileIntake.matches("x.mp3", "MZ".toByteArray()))
        assertFalse(FileIntake.matches("x.wav", "RIFF....WEBP".toByteArray()))
        assertFalse("not a text", FileIntake.matches("x.txt", bytes('a'.code, 0, 7)))
        assertFalse(FileIntake.matches("x.png", bytes(0xFF, 0xD8)))
        assertFalse(FileIntake.matches("x.csv", bytes(0x7F, 'E'.code, 'L'.code, 'F'.code)))
        assertFalse(FileIntake.matches("x.txt", "PK\u0003\u0004".toByteArray()))
        assertFalse(FileIntake.matches("x.xlsx", "<html>".toByteArray()))
    }

    /** ATT-17: Stop pressed while the very last piece is taken still counts, and nothing stays. */
    @Test fun stopDuringTheLastPieceIsStillAStop() {
        var stopped = false
        val file = File(folder.root, "last.txt")
        val problem = assertThrows(FileIntake.Refused::class.java) {
            FileIntake.receive(ByteArrayInputStream("words".toByteArray()), file, { !stopped }) { stopped = true }
        }.problem
        assertEquals(FileIntake.Problem.STOPPED, problem)
        assertFalse(file.exists())
    }

    /** The other app takes its permission back, or the screen goes away, half way: his folder is as it was. */
    @Test fun whateverEndsItEarlyLeavesHisFolderAsItWas() {
        val mine = File(folder.root, "mine.txt").apply { writeText("his own words") }
        fun halfWay(end: Exception) = object : InputStream() {
            private var first = true
            override fun read() = throw UnsupportedOperationException()
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (!first) throw end
                first = false
                return "part".toByteArray().also { it.copyInto(b, off) }.size
            }
        }
        fun arrive(end: Exception) = runCatching {
            StorageRecovery.land(File(folder.root, "new.txt")) {
                FileIntake.receive(halfWay(end), it, name = "new.txt") }
        }.exceptionOrNull()
        assertEquals(FileIntake.Problem.UNREADABLE, (
            arrive(SecurityException("revoked")) as FileIntake.Refused).problem)
        assertTrue("a cancellation stays one", arrive(CancellationException("gone")) is CancellationException)
        assertTrue(arrive(IllegalStateException("broken provider")) is IllegalStateException)
        assertEquals("no part, visible or hidden", listOf("mine.txt"), folder.root.list()!!.toList())
        assertEquals("his own words", mine.readText())
    }

    @Test fun officeKindClassificationDoesNotDivergeFromTheActualPackageReader() {
        assertEquals(OfficePackage.KINDS, AttachmentKinds.OFFICE)
    }
}
