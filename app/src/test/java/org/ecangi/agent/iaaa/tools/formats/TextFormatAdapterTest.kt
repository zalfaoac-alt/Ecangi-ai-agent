package org.ecangi.agent.iaaa.tools.formats

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.charset.Charset

class TextFormatAdapterTest {
    @get:Rule val folder = TemporaryFolder()

    private fun saved(text: String, charset: String) =
        String(text.toByteArray(Charset.forName(charset)), Charsets.ISO_8859_1)
        .let { TextFormatAdapter.decode(it.toByteArray(Charsets.ISO_8859_1)) }

    @Test fun lettersAreTheRealOnesWhateverProgramSavedTheFile() {
        val arabic = "الاسم;المبلغ\nسامر;450"
        val french = "Déjà payé à l'hôtel: reçu n° 12"
        assertEquals(arabic, saved(arabic, "UTF-8"))
        assertEquals(arabic, saved(arabic, "windows-1256"))
        assertEquals(french, saved(french, "windows-1252"))
        assertEquals(arabic, saved(arabic, "UTF-16"))
        assertEquals("a", TextFormatAdapter.decode("\uFEFFa".toByteArray()))
        assertEquals("", TextFormatAdapter.decode(ByteArray(0)))
    }

    @Test fun oneBrokenLetterDoesNotSpoilAUnicodeText() {
        val bytes = "مرحبا بك في إيغل اليوم وغداً".toByteArray()
        assertTrue(TextFormatAdapter.decode(bytes.copyOf(bytes.size - 1)).startsWith("مرحبا بك في إيغل"))
    }

    @Test fun aVeryLongTextIsReadFromItsBeginningAndSaysSo() = runBlocking {
        val file = File(folder.root, "big.log").apply { writeBytes(ByteArray(6 * 1024 * 1024) { 'a'.code.toByte() }) }
        assertTrue(TextFormatAdapter().extractText(file).endsWith("bytes were read. Tell the owner.]"))
    }
}
