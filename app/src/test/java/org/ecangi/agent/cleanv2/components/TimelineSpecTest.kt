package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimelineSpecTest {
    @Test fun eventsKeepTheirOrderAndWords() {
        val spec = checkNotNull(TimelineSpec.parse("""{"title":"المشروع","events":[
            {"when":"2026-01","what":"بداية"},{"when":"2026-12","what":"تسليم"}]}"""))
        assertEquals(listOf("2026-01", "2026-12"), spec.events.map { it.at })
        assertEquals("تسليم", spec.events.last().what)
    }

    @Test fun aBrokenOrEmptyTimelineStaysCode() {
        val many = (0..TimelineSpec.MAX_EVENTS).joinToString(",") { """{"when":"$it","what":"x"}""" }
        listOf("x", """{"events":[]}""", """{"events":[{"when":"","what":"x"}]}""", """{"events":[{"when":"1"}]}""",
            """{"events":[$many]}""").forEach { assertNull(it, TimelineSpec.parse(it)) }
    }
}
