package org.ecangi.agent.iaaa.orchestra

import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.option
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskFitTest {
    private val weather = option("mcp:a/get_forecast", "get_forecast", "Weather forecast for a city")
    private val sheet = option("mcp:b/read_sheet", "readSheet", "Read the rows of a spreadsheet for the user")
    private val pdf = option("mcp:c/pdf_to_text", "pdf_to_text", "Extract content")
    private val pool = listOf(weather, sheet, pdf)

    @Test fun theToolThatCoversTheNeedScoresHighest() {
        val s = TaskFit.score("weather forecast for the city", pool)
        assertTrue(s.getValue(weather) > ToolPicker.MIN_FIT)
        assertEquals(weather, s.maxByOrNull { it.value }!!.key)
        assertEquals(0.0, s.getValue(pdf), 0.0)
    }

    @Test fun shortWordsCountOnlyInAName() {
        val s = TaskFit.score("the pdf for a user", pool)
        assertEquals(pdf, s.maxByOrNull { it.value }!!.key)
        assertEquals("\"for\" in a description is no evidence", 0.0, s.getValue(weather), 0.0)
    }

    @Test fun wordEndingsAndCamelCaseDoNotHideATool() {
        val s = TaskFit.score("reading sheets", pool)
        assertEquals(sheet, s.maxByOrNull { it.value }!!.key)
    }

    @Test fun anUnrelatedToolNeverPassesOnCommonWordsAlone() {
        val s = TaskFit.score("book a dentist appointment with this clinic", pool)
        assertTrue(s.values.all { it < ToolPicker.MIN_FIT })
    }

    @Test fun theProvidersOwnRankingIsEvidenceAndFades() {
        val a = option("composio:A", "XQ_ONE", rank = 0); val b = option("composio:B", "XQ_TWO", rank = 3)
        val z = option("composio:Z", "XQ_LAST", rank = 30)
        val s = TaskFit.score("convert currency", listOf(a, b, z))
        assertTrue(s.getValue(a) > s.getValue(b) && s.getValue(b) > s.getValue(z))
        assertTrue(s.getValue(z) >= ToolPicker.MIN_FIT)
    }

    @Test fun oneUnknownWordDoesNotHideTheOnlyRightTool() {
        val only = option("mcp:d/translate_text", "translate_text", "Translate text")
        assertTrue(TaskFit.score("translate text translation", listOf(only)).getValue(only) > ToolPicker.MIN_FIT)
    }

    @Test fun theActionSharedByAllRightToolsStillCounts() {
        val named = option("mcp:s1/translate", "translate", "Translate")
        val fuller = option("composio:DEEPL_TRANSLATE", "DEEPL_TRANSLATE", "Translate text")
        val s = TaskFit.score("translate text", listOf(named, fuller))
        assertTrue(s.getValue(named) >= ToolPicker.MIN_FIT && s.getValue(fuller) > s.getValue(named))
    }

    @Test fun nothingToCompareIsZeroNotAnError() {
        assertTrue(TaskFit.score("anything", emptyList()).isEmpty())
        assertEquals(0.0, TaskFit.score("a of", listOf(weather)).getValue(weather), 0.0)
    }
}
