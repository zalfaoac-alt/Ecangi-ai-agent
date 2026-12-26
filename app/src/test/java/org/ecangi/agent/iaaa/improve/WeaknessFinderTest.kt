package org.ecangi.agent.iaaa.improve

import org.ecangi.agent.iaaa.learning.ExperienceState
import org.ecangi.agent.iaaa.learning.LearningDay
import org.ecangi.agent.iaaa.learning.Tally
import org.ecangi.agent.iaaa.selfimprove.FailureLog
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeaknessFinderTest {
    @Test fun existingFailureEvidenceAndExperienceCountsWithoutPrivateExamples() {
        val at = 1798240000000L
        val events = (1..4).map {
            FailureLog.Event(at - it, FailureLog.Kind.TOOL_FAILURE, "synthetic-tool", "secret fixture")
        }
        val day = LocalDate.of(2026, 12, 26)
        val experience = ExperienceState((0..2).associate {
            day.minusDays(it.toLong()) to LearningDay(tools = mapOf("synthetic-tool" to Tally(0, 30, 3)))
        })
        val found = WeaknessFinder.rank(events, experience, emptyList(), day, at)
        val repeated = found.single { it.source == WeaknessFinder.Source.FAILURE_LOG }
        assertEquals(4, repeated.failures)
        assertNull(repeated.opportunities)
        val route = found.single { it.source == WeaknessFinder.Source.EXPERIENCE }
        assertEquals(90, route.failures)
        assertEquals(90, route.opportunities)
        assertFalse(found.toString().contains("secret fixture"))
    }

    @Test fun noEvidenceReturnsNoClaim() {
        assertTrue(WeaknessFinder.rank(emptyList(), ExperienceState(), emptyList(),
            LocalDate.of(2026, 12, 26), 1798240000000L).isEmpty())
    }
}
