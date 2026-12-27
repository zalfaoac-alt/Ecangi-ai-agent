package org.ecangi.agent.cleanv2.components

import java.io.File
import org.ecangi.agent.iaaa.provider.FreeProviderSlot
import org.ecangi.agent.cleanv2.speaking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WhyNotTest {
    @Test fun theFirstReasonThatHoldsIsSaid() = speaking("en") {
        assertEquals("b", WhyNot.first(false to "a", true to "b", true to "c"))
        assertNull(WhyNot.first(false to "a"))
        assertNull(WhyNot.working(false))
        assertEquals("Wait until the current work ends.", WhyNot.working(true))
        assertEquals("Answer the approval card first.", WhyNot.approval(true))
    }

    /** The sentence and the switch never disagree: whatever cannot be used has a reason, and only that. */
    @Test fun aFreeProfileThatCannotBeTestedAlwaysSaysWhy() {
        for (slot in FreeProviderSlot.entries) for (confirmed in listOf(false, true)) for (busy in listOf(false, true))
            assertEquals("$slot $confirmed $busy", freeProfileCanQualify(slot, confirmed, busy),
                freeProfileWhyNot(slot, confirmed, busy) == null)
    }

    /** UI-12 for every screen, also those written later: a button or a switch that can be off says why. */
    @Test fun everyButtonThatCanBeOffSaysWhy() {
        val silent = File("src/main/java").walkTopDown().filter { it.extension == "kt" }.flatMap { file ->
            val text = file.readText()
            Regex("\\b(TextButton|IconButton|PressIconButton|Button|OutlinedButton|Checkbox|Switch)\\(").findAll(
                text).mapNotNull { call ->
                val inside = text.substring(call.range.last + 1, closing(text, call.range.last))
                val off = Regex("\\benabled = (?!true)").containsMatchIn(inside)
                if (off && ".why(" !in inside) "${file.name}: ${inside.take(80)}" else null
            }
        }.toList().filterNot { it.startsWith("PressFeedback.kt") }   // it hands the caller's own modifier on
        assertEquals(emptyList<String>(), silent)
    }

    private fun closing(text: String, open: Int): Int {
        var depth = 0
        for (at in open until text.length) when (text[at]) {
            '(' -> depth++
            ')' -> if (--depth == 0) return at
        }
        return text.length
    }
}
