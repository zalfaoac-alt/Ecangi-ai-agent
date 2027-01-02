package org.ecangi.agent.cleanv2

import java.io.File
import java.util.Locale
import org.ecangi.agent.iaaa.QuietHours
import org.junit.Assert.assertEquals
import org.junit.Test

/** Owner's rule: digits are always 0-9. A "%d" follows the language of the phone and writes ٠-٩ in Arabic. */
class WesternNumbersTest {
    @Test fun noTextOfTheAppLetsTheLanguageChooseTheDigits() {
        val folders = File("src/main/res").listFiles { f -> f.name.startsWith("values") }.orEmpty()
        val found = folders.flatMap { it.listFiles().orEmpty().toList() }.flatMap { file ->
            Regex("%(\\d+\\$)?[-+0, #]*\\d*(\\.\\d+)?[dfxe]\\b").findAll(file.readText()).map {
                file.path + ": " + it.value }.toList()
        }
        assertEquals("write %1\$s instead", emptyList<String>(), found)
    }

    @Test fun noNumberIsFormattedInTheCodeWithoutSayingInWhichLanguage() {
        val bare = Regex("\"[^\"\\n]*%[-+0,]*\\d*(?:\\.\\d+)?[df][^\"\\n]*\"\\s*\\.format\\((?!\\s*(?:java\\.util\\.)?Locale)")
        val lone = Regex("String\\.format\\(\\s*\"")
        val found = File("src/main/java").walkTopDown().filter { it.extension == "kt" }.flatMap { file ->
            val text = file.readText()
            (bare.findAll(text) + lone.findAll(text)).map { file.path + ": " + it.value }
        }.toList()
        assertEquals(emptyList<String>(), found)
    }

    @Test fun theQuietHoursAreWrittenWithWesternDigitsInArabic() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-EG-u-nu-arab"))
            assertEquals("ساعات الهدوء: 10:00 PM – 7:00 AM", QuietHours.title("ar", 1))
        } finally { Locale.setDefault(before) }
    }
}
