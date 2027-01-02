package org.ecangi.agent.iaaa.documents

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/** What it does on a phone is in FileViewerDeviceTest and DocumentsAndroidTest. */
class PhonePdfTest {
    @get:Rule val folder = TemporaryFolder()
    private var asked = 0
    private val phone = { file: File -> asked += 1; file.readText(Charsets.ISO_8859_1).take(5) }

    @After fun clean() = PhonePdf.startAgain()

    private fun pdf(name: String, pages: Int = 1, lock: Boolean = false) = File(folder.root, name).also { file ->
        PDDocument().use { made ->
            repeat(pages) { made.addPage(PDPage()) }
            if (lock) made.protect(StandardProtectionPolicy("owner", "user", AccessPermission()))
            made.save(file)
        }
    }

    @Test fun theFileIsReadFirstOnlyWhereThePhoneRemembersErrors() {
        assertEquals(setOf(26, 27), (26..36).filter(PhonePdf::remembersErrors).toSet())
    }

    @Test fun thePhoneNeverGetsAFileThatItWouldRefuse() {
        val broken = File(folder.root, "broken.pdf").apply { writeText("not a pdf") }
        assertThrows(IOException::class.java) { PhonePdf.checked(broken, phone) }
        assertThrows(SecurityException::class.java) { PhonePdf.checked(pdf("locked.pdf", lock = true), phone) }
        assertThrows(IOException::class.java) { PhonePdf.checked(pdf("empty.pdf", pages = 0), phone) }
        assertThrows(IOException::class.java) { PhonePdf.checked(File(folder.root, "gone.pdf"), phone) }
        assertEquals(0, asked)
        assertEquals("%PDF-", PhonePdf.checked(pdf("sound.pdf"), phone))
        assertEquals(1, asked)
    }

    /** Dot's witness PDF-PREFLIGHT-01: other bytes under the same name, size and date are another file. */
    @Test fun changedBytesAreReadAgainAlsoWhenNothingElseChanged() {
        val file = pdf("same.pdf")
        val (size, date) = file.length() to file.lastModified()
        PhonePdf.checked(file, phone)
        file.writeBytes(ByteArray(size.toInt()) { 'x'.code.toByte() })
        assertTrue(file.setLastModified(date) && file.length() == size && file.lastModified() == date)
        assertThrows(IOException::class.java) { PhonePdf.checked(file, phone) }
        assertEquals(1, asked)
        PhonePdf.checked(pdf("same.pdf"), phone)
        assertEquals(2, asked)
    }

    /** A file written over between the check and the opening does not reach the phone, and no copy is left. */
    @Test fun thePhoneGetsTheBytesThatWereRead() {
        val file = pdf("moving.pdf")
        val bytes = file.readBytes()
        val copy = PhonePdf.checked(file) { given ->
            file.writeText("not a pdf")
            assertArrayEquals(bytes, given.readBytes())
            given
        }
        assertFalse(copy.exists())
    }

    @Test fun afterARefusalThePhoneIsNotAskedAgain() {
        val sound = pdf("sound.pdf")
        assertThrows(FileNotFoundException::class.java) { PhonePdf.checked(sound) { throw FileNotFoundException() } }
        assertEquals("%PDF-", PhonePdf.checked(sound, phone))
        assertThrows(IOException::class.java) { PhonePdf.checked(sound) { throw IOException("corrupted") } }
        assertThrows(PhonePdf.Spent::class.java) { PhonePdf.checked(sound, phone) }
        assertEquals(1, asked)
    }

    /**
     * Dot's witness FD-01: the phone's reader is out of work, and a damaged, empty or locked file is still named as
     * one.
     */
    @Test fun afterARefusalEveryFileIsStillReadByEagleItself() {
        val broken = File(folder.root, "broken.pdf").apply { writeText("%PDF-1.4\nnot a valid pdf\n") }
        assertThrows(IOException::class.java) { PhonePdf.checked(pdf("sound.pdf")) { throw IOException("refused") } }
        listOf(broken, pdf("empty.pdf", pages = 0), File(folder.root, "gone.pdf")).forEach { file ->
            val said = runCatching { PhonePdf.checked(file, phone) }.exceptionOrNull()
            assertTrue("${file.name}: $said", said is IOException && said !is PhonePdf.Spent)
        }
        assertThrows(SecurityException::class.java) { PhonePdf.checked(pdf("locked.pdf", lock = true), phone) }
        assertThrows(PhonePdf.Spent::class.java) { PhonePdf.checked(pdf("another.pdf", pages = 2), phone) }
        assertEquals(0, asked)
    }

    /** One place that opens the phone's reader without this check would spoil it for all the others. */
    @Test fun noOtherPlaceOpensThePhonesReader() {
        val opens = File("src/main/java").walkTopDown().filter { it.extension == "kt" }
            .filter { Regex("""\bPdfRenderer\(""").containsMatchIn(it.readText()) }.map { it.name }.toList()
        assertEquals(listOf("PhonePdf.kt"), opens)
    }
}
