package org.ecangi.agent.iaaa.documents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What it does on a phone is in FileViewerDeviceTest and DocumentsAndroidTest. */
class PhonePdfTest {
    @Test fun theCountIsKeptOnlyWhereThePhoneMiscounts() {
        assertEquals(setOf(26, 27), (26..36).filter(PhonePdf::miscounts).toSet())
    }

    /** One reader opened elsewhere and closed would shut the engine down for all of them on Android 8. */
    @Test fun noOtherPlaceOpensThePhonesReader() {
        val opens = File("src/main/java").walkTopDown().filter { it.extension == "kt" }
            .filter { Regex("""\bPdfRenderer\(""").containsMatchIn(it.readText()) }.map { it.name }.toList()
        assertTrue("$opens", opens == listOf("PhonePdf.kt"))
    }
}
