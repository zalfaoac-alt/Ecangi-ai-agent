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
    private fun cover(need: String, tools: List<ToolOption> = pool) =
        TaskFit.score(need, tools).mapValues { it.value.cover }

    @Test fun theToolThatCoversTheNeedScoresHighest() {
        val s = cover("weather forecast for the city")
        assertTrue(s.getValue(weather) > ToolPicker.MIN_FIT)
        assertEquals(weather, s.maxByOrNull { it.value }!!.key)
        assertEquals(0.0, s.getValue(pdf), 0.0)
    }

    @Test fun shortWordsCountOnlyInAName() {
        val s = cover("the pdf for a user")
        assertEquals(pdf, s.maxByOrNull { it.value }!!.key)
        assertEquals("\"for\" in a description is no evidence", 0.0, s.getValue(weather), 0.0)
    }

    @Test fun wordEndingsAndCamelCaseDoNotHideATool() {
        val s = cover("reading sheets")
        assertEquals(sheet, s.maxByOrNull { it.value }!!.key)
    }

    @Test fun anUnrelatedToolNeverPassesOnCommonWordsAlone() {
        val s = cover("book a dentist appointment with this clinic")
        assertTrue(s.values.all { it < ToolPicker.MIN_FIT })
    }

    @Test fun aProvidersOrderAloneIsNoFit() {
        val ranked = option("composio:Z", "UNRELATED_WEATHER_RADAR", "wind speed", rank = 0)
        val fit = TaskFit.score("translate medical report", listOf(ranked)).getValue(ranked)
        assertEquals(0.0, fit.cover, 0.0); assertEquals(false, fit.action)
    }

    @Test fun theActionIsToldApartFromTheObject() {
        val delete = option("mcp:d/delete_document", "delete_document", "Delete a document")
        val translate = option("mcp:t/translate_document", "translate_document", "Translate a document")
        val s = TaskFit.score("translate document", listOf(delete, translate))
        assertEquals(false, s.getValue(delete).action); assertEquals(true, s.getValue(translate).action)
    }

    @Test fun oneUnknownWordDoesNotHideTheOnlyRightTool() {
        val only = option("mcp:d/translate_text", "translate_text", "Translate text")
        assertTrue(cover("translate text translation", listOf(only)).getValue(only) > ToolPicker.MIN_FIT)
    }

    @Test fun theActionSharedByAllRightToolsStillCounts() {
        val named = option("mcp:s1/translate", "translate", "Translate")
        val fuller = option("composio:DEEPL_TRANSLATE", "DEEPL_TRANSLATE", "Translate text")
        val s = cover("translate text", listOf(named, fuller))
        assertTrue(s.getValue(named) >= ToolPicker.MIN_FIT && s.getValue(fuller) > s.getValue(named))
    }

    @Test fun nothingToCompareIsZeroNotAnError() {
        assertTrue(TaskFit.score("anything", emptyList()).isEmpty())
        assertEquals(0.0, cover("a of", listOf(weather)).getValue(weather), 0.0)
    }
}
