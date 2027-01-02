package org.ecangi.agent.cleanv2.components

import java.io.File
import org.ecangi.agent.cleanv2.speaking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RestoreWordsTest {
    @Test fun aRestoreIsToldInHisLanguageWithItsCounts() {
        val report = "Restore verified (captured sections: restored 3, kept local 1, excluded by rule 0). facts: " +
            "12, conversations: 4, " +
            "projects: 2, usage days: 9 Not in this backup: reminders."
        val shown = speaking("ar") { RestoreWords.done(report) }
        assertTrue(shown, "المعلومات: 12، المحادثات: 4، المشاريع: 2" in shown && "ما ليس في هذه النسخة" in shown)
        assertFalse(shown, Regex("[A-Za-z]").containsMatchIn(shown))
        assertEquals(1, speaking("ar") { RestoreWords.done("Restore completed and verified.") }.lines().size)
    }

    @Test fun everyFailureIsToldInHisLanguage() {
        val shown = listOf("This backup cannot be used (wrong passphrase", "The device key was lost.",
            "The device key is unavailable.",
            "Restore did not complete (projects).", "Restore could not be verified: x", null).map {
                speaking("ar") { RestoreWords.failed(it) } }
        assertEquals(shown.size, shown.toSet().size)
        shown.forEach { assertFalse(it, Regex("[A-Za-z]").containsMatchIn(it)) }
    }

    /** The words are found by how the English sentence begins: a changed sentence must be changed here too. */
    @Test fun theSentencesLookedForAreTheOnesTheMemoryWrites() {
        val folder = File("src/main/java/org/ecangi/agent/iaaa/deepmemory")
        val written = folder.listFiles().orEmpty().joinToString("\n") { it.readText() }
        listOf("This backup cannot be used", "The device key was lost", "The device key is unavailable",
            "Restore did not complete",
            "Restore could not be verified", "Not in this backup", "cannot be opened; it was left as it is",
                "old copy that differed from the vault",
            "facts: \$facts, conversations: \$conversations, projects: \$projects").forEach {
                assertTrue(it, it in written) }
    }
}
