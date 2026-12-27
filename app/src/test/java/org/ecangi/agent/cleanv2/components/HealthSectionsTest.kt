package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.diag.Fault
import org.ecangi.agent.iaaa.diag.Incident
import org.ecangi.agent.iaaa.diag.Service
import org.ecangi.agent.iaaa.diag.ServiceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthSectionsTest {
    private val service = Service(Service.Kind.MODEL, "My model")

    @Test fun `his screen shows the name he gave and one of four states`() {
        val states = listOf(ServiceState(service), ServiceState(service, 5),
            ServiceState(service, 5, 1, 6, 6, Fault.SERVER),
            ServiceState(service, 5, 2, 6, 6, Fault.KEY_REFUSED)).map(HealthWords::service)
        assertTrue(states.all { it.startsWith("My model: ") })
        assertEquals(4, states.map { it.substringBefore(" · ") }.toSet().size)
        assertEquals(6, Fault.entries.map { HealthWords.service(ServiceState(service, 0, 1, 6, 6, it)) }.toSet().size)
    }

    /** Dot, QF-02: eight states, eight different words, in each of his languages. */
    @Test fun `each state of a problem has its own words in every language`() {
        val before = java.util.Locale.getDefault()
        try {
            listOf("ar", "en", "fr").forEach { language ->
                java.util.Locale.setDefault(java.util.Locale.forLanguageTag(language))
                val words = Incident.Status.entries.map(HealthWords::status)
                assertEquals("$language: $words", Incident.Status.entries.size, words.toSet().size)
                assertEquals("$language: $words", language != "ar", words.none { word -> word.any { it in 'ء'..'ي' } })
            }
        } finally { java.util.Locale.setDefault(before) }
    }

    @Test fun `the story of a problem keeps its order and its return`() {
        val i = Incident("f", "c", "r", Incident.Severity.P2, "t").moved(Incident.Status.DETECTED, 1, "a")
            .moved(Incident.Status.VERIFIED_RESOLVED, 2, "b").moved(Incident.Status.REOPENED, 3, "c")
        val lines = HealthWords.story(i).map { it.substringBefore(" · ") }
        assertEquals(3, lines.toSet().size)
        assertFalse(lines[1] == lines[2])
        assertEquals(1, i.returns)
    }
}
