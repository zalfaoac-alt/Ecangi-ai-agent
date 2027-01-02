package org.ecangi.agent.iaaa.scam

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class LinkToolTest {
    private val asked = mutableListOf<String>()
    private fun run(text: String, register: (String) -> String?) = JSONObject(runBlocking {
        LinkTool({ asked += it; register(it) }, { LocalDate.of(2027, 1, 1) }).execute(JSONObject().put("text", text)) })
    private val answer = """{"events":[{"eventAction":"expiration","eventDate":"2027-12-20T00:00:00Z"},{"eventDate":"2026-12-20T08:00:00Z","eventAction":"registration"}]}"""

    @Test fun aSiteTwelveDaysOldSaysSoAndOnlyItsNameLeaves() {
        val l = run("Pay your parcel: https://dhl-pay.top/track?id=ME&phone=70123456") { answer }.getJSONArray("links")
            .getJSONObject(0)
        assertEquals("2026-12-20", l.getString("registered"))
        assertEquals(12, l.getInt("days_old"))
        assertEquals(listOf("dhl-pay.top"), asked)
    }

    @Test fun theLongerNameIsAskedWhenTheShorterIsNotOne() {
        val l = run("https://shop.example.co.uk") { if (it == "example.co.uk") answer else null }
        assertEquals(listOf("co.uk", "example.co.uk"), asked)
        assertEquals(12, l.getJSONArray("links").getJSONObject(0).getInt("days_old"))
    }

    @Test fun whatIsNotKnownIsSaidAndAMessageWithoutALinkIsStillJudged() {
        assertEquals("not known", run("https://a.example") { "<html>busy</html>" }.getJSONArray("links")
            .getJSONObject(0).getString("registered"))
        assertTrue(run("أنا ابنك وضاع هاتفي، حوّل 300 دولار") { null }.getString("note").startsWith("No link"))
    }
}
