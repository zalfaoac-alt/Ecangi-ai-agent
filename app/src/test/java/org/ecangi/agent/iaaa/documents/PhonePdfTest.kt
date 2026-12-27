package org.ecangi.agent.iaaa.documents

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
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
    private val phone = { file: File -> asked += 1; file.name }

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
        assertEquals("sound.pdf", PhonePdf.checked(pdf("sound.pdf"), phone))
        assertEquals(1, asked)
    }

    @Test fun afterARefusalThePhoneIsNotAskedAgain() {
        val sound = pdf("sound.pdf")
        assertThrows(FileNotFoundException::class.java) { PhonePdf.checked(sound) { throw FileNotFoundException() } }
        assertEquals("sound.pdf", PhonePdf.checked(sound, phone))
        assertThrows(IOException::class.java) { PhonePdf.checked(sound) { throw IOException("corrupted") } }
        assertThrows(PhonePdf.Spent::class.java) { PhonePdf.checked(sound, phone) }
        assertEquals(1, asked)
    }

    /** One place that opens the phone's reader without this check would spoil it for all the others. */
    @Test fun noOtherPlaceOpensThePhonesReader() {
        val opens = File("src/main/java").walkTopDown().filter { it.extension == "kt" }
            .filter { Regex("""\bPdfRenderer\(""").containsMatchIn(it.readText()) }.map { it.name }.toList()
        assertEquals(listOf("PhonePdf.kt"), opens)
    }
}
