package org.ecangi.agent.iaaa.screen

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenReadyTest {
    private var clock = 10_000L
    private fun await(lastChange: () -> Long) =
        runBlocking { ScreenReady.await(300, { clock }, lastChange) { clock += it } }

    @Test fun aQuietScreenIsReadAtOnce() {
        assertTrue(await { 0L })
        assertEquals(10_300L, clock)
    }

    @Test fun aSlowPageIsReadOnlyAfterItStopsChanging() {
        assertTrue(await { minOf(clock, 13_000L) })
        assertTrue("$clock", clock in 13_400L..13_500L)
    }

    @Test fun aScreenThatNeverRestsIsReadAtTheEndOfTheLongestWait() {
        assertFalse(await { clock })
        assertTrue(clock - 10_000L in ScreenReady.LONGEST_MS..ScreenReady.LONGEST_MS + 100)
    }

    @Test fun aScreenReadWhileItChangesSaysSo() {
        assertTrue(ScreenReady.moving(1_000, 900))
        assertFalse(ScreenReady.moving(1_000, 1_000 - ScreenReady.QUIET_MS))
        assertFalse("nothing was ever seen to change", ScreenReady.moving(100, 0))
        val still = org.json.JSONObject(ScreenPolicy.toJson("app", emptyList()))
        val moving = org.json.JSONObject(ScreenPolicy.toJson("app", emptyList(), moving = true))
        assertFalse(still.has("still_changing"))
        assertTrue(moving.getBoolean("still_changing") && moving.getString("note").contains("read it again"))
    }
}
