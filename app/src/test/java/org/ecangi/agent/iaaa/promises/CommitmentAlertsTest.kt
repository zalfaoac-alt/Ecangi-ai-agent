package org.ecangi.agent.iaaa.promises

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The words of every alert, as they are in the app's three languages. */
class CommitmentAlertsTest {
    private val line = Regex("<string name=\"(commit_[a-z_]+)\">(.*)</string>")
    private val slot = Regex("%[1-9]\\$[sd]")
    private fun strings(folder: String) = line.findAll(File("src/main/res/$folder/commitment_strings.xml").readText())
        .associate { it.groupValues[1] to it.groupValues[2] }

    @Test fun everyLanguageSaysTheSameThingsWithTheSameSlots() {
        val english = strings("values")
        assertTrue(english.size > 100)
        listOf("values-ar", "values-fr").map(::strings).forEach { other ->
            assertEquals(english.keys, other.keys)
            english.forEach { (name, text) ->
                assertEquals(name, slot.findAll(text).map { it.value }.toSet(),
                    slot.findAll(other.getValue(name)).map { it.value }.toSet())
            }
        }
    }

    @Test fun theLockScreenTextHoldsNoNameOrSentence() {
        listOf("values", "values-ar", "values-fr").forEach { folder ->
            assertFalse(slot.containsMatchIn(strings(folder).getValue("commit_alert_hidden")))
            assertFalse(slot.containsMatchIn(strings(folder).getValue("commit_alert_title")))
        }
    }
}
