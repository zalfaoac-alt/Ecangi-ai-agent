package org.ecangi.agent.cleanv2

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

    @Test fun theBeginningOfAFileMustFitItsName() {
        fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }
        assertTrue(FileIntake.matches("x.JPG", bytes(0xFF, 0xD8, 0xFF)))
        assertTrue(FileIntake.matches("x.docx", "PK\u0003\u0004".toByteArray()))
        assertTrue(FileIntake.matches("x.webp", "RIFF....WEBP".toByteArray()))
        assertTrue(FileIntake.matches("notes.txt", "مرحبا".toByteArray()))
        assertTrue("an unknown kind is left to the reader", FileIntake.matches("x.heic", bytes(1, 2)))
        assertFalse(FileIntake.matches("x.png", bytes(0xFF, 0xD8)))
        assertFalse(FileIntake.matches("x.csv", bytes(0x7F, 'E'.code, 'L'.code, 'F'.code)))
        assertFalse(FileIntake.matches("x.txt", "PK\u0003\u0004".toByteArray()))
        assertFalse(FileIntake.matches("x.xlsx", "<html>".toByteArray()))
    }
}
