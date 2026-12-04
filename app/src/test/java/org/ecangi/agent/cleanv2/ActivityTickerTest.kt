package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.execution.ActivityFeed
import org.junit.Assert.assertEquals
import org.junit.Test

class ActivityTickerTest {
    @Test fun theFeedKeepsOnlyTheNewestLines() {
        val before = ActivityFeed.lines.value.size
        repeat(ActivityFeed.MAX + 5) { ActivityFeed.post("line $it") }
        val lines = ActivityFeed.lines.value
        assertEquals(ActivityFeed.MAX, lines.size)
        assertEquals("line ${ActivityFeed.MAX + 4}", lines.last())
        assertEquals(true, before <= ActivityFeed.MAX)
    }

    @Test fun anEmptyLineIsIgnored() {
        val count = ActivityFeed.lines.value.size
        ActivityFeed.post("   ")
        assertEquals(count, ActivityFeed.lines.value.size)
    }

    @Test fun theTickerShowsADefaultWhenEmpty() {
        assertEquals("Eagle جاهز", tickerText(emptyList()))
        assertEquals("a   •   b", tickerText(listOf("a", "b")))
    }

    @Test fun theAvatarWaitsBeforeItListens() {
        assertEquals(AvatarMood.WAITING, avatarMood(active = true, waiting = true))
        assertEquals(AvatarMood.LISTENING, avatarMood(active = true, waiting = false))
        assertEquals(AvatarMood.IDLE, avatarMood(active = false, waiting = false))
    }
}
