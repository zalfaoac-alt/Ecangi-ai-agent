package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApprovalVoiceNoticeTest {
    private class Fixture {
        val spoken = mutableListOf<String>()
        val completions = mutableListOf<() -> Unit>()
        var stops = 0
        val cue = ApprovalVoiceNotice({ words, done -> spoken += words; completions += done }, { stops++ })
    }

    @Test fun pendingIsSpokenOnceAndClearStopsOnlyTheNotice() {
        val f = Fixture()
        f.cue.observe("private-file-id", true, "en")
        f.cue.observe("private-file-id", true, "en")
        assertEquals(1, f.spoken.size)
        assertTrue(f.spoken.single().contains("approve or deny"))
        assertFalse(f.spoken.single().contains("private-file-id"))
        f.cue.observe(null, true, "en")
        f.cue.observe(null, true, "en")
        assertEquals(1, f.stops)
    }

    @Test fun mutedOrInactiveRequestsNeverReplayWhenEnabled() {
        val f = Fixture()
        f.cue.observe("muted", false, "ar")
        f.cue.observe("muted", true, "ar")
        assertTrue(f.spoken.isEmpty())
        f.cue.observe("new", true, "ar")
        assertTrue(f.spoken.single().contains("الموافقة أو الرفض"))
        f.cue.observe("new", false, "ar")
        f.cue.observe("new", true, "ar")
        assertEquals(1, f.spoken.size)
        assertEquals(1, f.stops)
    }

    @Test fun staleCompletionCannotClearTheNewNotice() {
        val f = Fixture()
        f.cue.observe("first", true, "fr")
        f.cue.observe("second", true, "fr")
        f.completions.first().invoke()
        f.cue.stopNotice()
        assertEquals(2, f.stops)
    }

    @Test fun finishingTheCueCannotStopTheFollowingAnswer() {
        val f = Fixture()
        f.cue.observe("first", true, "en")
        f.completions.single().invoke()
        f.cue.stopNotice()
        f.cue.observe(null, true, "en")
        assertEquals(0, f.stops)
    }
}
