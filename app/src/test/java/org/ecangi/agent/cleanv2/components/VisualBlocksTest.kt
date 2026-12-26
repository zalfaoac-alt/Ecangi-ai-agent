package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VisualBlocksTest {
    private val pie = """{"type":"pie","title":"المصروف","labels":["بيت","سيارة"],"values":[300,100]}"""

    @Test fun eachNamedBlockIsRecognisedAndOrdinaryCodeIsNot() {
        assertTrue(VisualBlock.of(pie, "chart") is ChartSpec)
        assertTrue(VisualBlock.of("graph TD\nA-->B", "mermaid") is DiagramSpec)
        assertTrue(VisualBlock.of("""{"events":[{"when":"1","what":"x"}]}""", "Timeline") is TimelineSpec)
        assertNull(VisualBlock.of(pie, "json"))
        assertNull(VisualBlock.of("broken", "chart"))
    }

    @Test fun copyingAnAnswerGivesWordsNeverTheInnerCode() {
        val words = VisualBlock.inWords("قبل\n```chart\n$pie\n```\nبعد\n```kotlin\nval a = 1\n```")
        assertEquals("قبل\nالمصروف\n- بيت: 300 (75.0%)\n- سيارة: 100 (25.0%)\nبعد\n```kotlin\nval a = 1\n```", words)
        val tool = """{"inputs":[{"name":"x","label":"العدد","value":"4"}],
            "results":[{"label":"الضعف","formula":"x*2"}]}"""
        assertEquals("- العدد: 4\n- الضعف: 8", VisualBlock.inWords("```calculator\n$tool\n```"))
        assertFalse(VisualBlock.inWords("```form\n{\"fields\":[{\"label\":\"المدينة\"}]}\n```").contains("{"))
    }
}
