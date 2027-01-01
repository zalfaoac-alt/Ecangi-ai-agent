package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.speaking
import org.ecangi.agent.iaaa.SourceLedger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MemoryScreenTest {
    @Test fun titleShowsTheCountOfTheVisibleList() {
        speaking("en") {
            assertEquals("Memory (3)", memoryTitle(MemoryView.ENTRIES, 3, 1))
            assertEquals("Trash (1)", memoryTitle(MemoryView.TRASH, 3, 1))
        }
        speaking("ar") { assertEquals("السلة (1)", memoryTitle(MemoryView.TRASH, 3, 1)) }
    }

    /** What he sees of a page: when it was read and how long it is, no codes. */
    @Test fun aPageIsDescribedWithoutCodes() = speaking("en") {
        val shown = readOn(SourceLedger.Entry("id-77", "https://a.example", 1_782_000_000L, 200, "cafe1234", 12_345))
        assertTrue(shown, shown.startsWith("Eagle read it: ") && shown.endsWith("Characters: 12,345"))
        assertTrue(shown, listOf("id-77", "cafe1234", "HTTP").none { it in shown })
    }

    /** LNG: no screen writes a fixed English sentence; names and addresses are the only exceptions. */
    @Test fun noScreenHasAFixedEnglishSentence() {
        val names = setOf("Eagle", "https://…", "Gemma 4 26B", "GLM-4.7-Flash")
        val fixed = File("src/main/java").walkTopDown().filter { it.extension == "kt" }.flatMap { file ->
            Regex("\\bText\\(\"([^\"$]*[A-Za-z]{3}[^\"$]*)\"").findAll(file.readText()).map { it.groupValues[1] }
                .filterNot { it in names }.map { "${file.name}: $it" }
        }.toList()
        assertEquals(emptyList<String>(), fixed)
    }
}
