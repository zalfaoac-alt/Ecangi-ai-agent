package org.ecangi.agent.iaaa.learning

import org.junit.Assert.assertEquals
import org.junit.Test

class ExperienceTest {
    @Test fun everyHourBelongsToTheSamePartTheModelIsTold() {
        val byPart = (0..23).groupBy { DayPart.of(it) }
        assertEquals((5..11).toList(), byPart[DayPart.MORNING])
        assertEquals((12..16).toList(), byPart[DayPart.AFTERNOON])
        assertEquals((17..21).toList(), byPart[DayPart.EVENING])
        assertEquals(listOf(0, 1, 2, 3, 4, 22, 23), byPart[DayPart.NIGHT])
    }

    @Test fun aDayAddsOneRequestAndOneOutcomePerTool() {
        val day = LearningDay().plus(DayPart.EVENING, mapOf("web_search" to Outcome.WORKED, "dial" to Outcome.DECLINED))
            .plus(DayPart.EVENING, mapOf("web_search" to Outcome.FAILED))
            .plus(DayPart.NIGHT, emptyMap())
        assertEquals(mapOf(DayPart.EVENING to 2, DayPart.NIGHT to 1), day.parts)
        assertEquals(Tally(1, 1, 0), day.tools["web_search"])
        assertEquals(Tally(0, 0, 1), day.tools["dial"])
        assertEquals(2, day.tools.getValue("web_search").runs)
        assertEquals(1, day.tools.getValue("dial").asked)
    }
}
