package org.ecangi.agent.cleanv2.voice

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SpokenTurnTest {
    private val base = JSONArray().put(JSONObject().put("role", "system").put("content", "base"))

    @After fun off() = TalkSwitch.off()

    @Test fun aWrittenTurnIsLeftAsItIs() = assertSame(base, SpokenTurn.hinted(base))

    @Test fun aSpokenTurnTellsTheMindItWillBeHeard() {
        TalkSwitch.start()
        val told = SpokenTurn.hinted(base)
        assertEquals(1, base.length())
        assertEquals(2, told.length())
        assertEquals("system", told.getJSONObject(1).getString("role"))
        assertTrue(told.getJSONObject(1).getString("content").contains("read aloud"))
        assertTrue("his approval is still needed", told.getJSONObject(1).getString("content").contains("approval"))
    }
}
