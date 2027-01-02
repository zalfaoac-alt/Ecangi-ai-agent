package org.ecangi.agent.iaaa.mind

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.mind.OwnerRequest.Limit
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The mind understands; the code only holds it to what the owner really said. */
class OwnerRequestTest {
    /** However he words it, in any language or dialect, nothing is closed until the mind itself writes down a limit. */
    @Test fun noWordOfHisClosesAnything() = listOf("Use only these numbers: 2 and 3", "plan my week, only on paper",
        "خطة على الورق بس", "احسب السعر من المعطيات فقط", "sans internet", "bala net please", "只用这些数据").forEach {
            words ->
        val request = OwnerRequest(listOf(words))
        listOf("web_search", "read_web_page", "recall", "set_alarm", "project_update", "composio_search").forEach {
            assertNull("$words / $it", request.refusal(it)) }
        assertTrue(request.mayStudy())
    }

    @Test fun aLimitHoldsInAnyLanguageOnceItIsInHisWords() = listOf("ما تفتش عالنت أبداً" to "ما تفتّش عالنت",
        "Bitte nicht im Internet suchen!" to "nicht im internet suchen", "请不要上网搜索" to "不要上网",
        "İnternete bakma lütfen" to "internete bakma", "Réponds sans internet." to "SANS INTERNET").forEach {
            (said, quote) ->
        val request = OwnerRequest(listOf("أسئلة أخرى", said))
        assertTrue(said, request.limit(Limit.NO_WEB, quote))
        assertEquals(OwnerRequest.OUTSIDE_CODE, request.refusal("web_search"))
        assertEquals(OwnerRequest.OUTSIDE_CODE, request.refusal("read_web_page"))
        assertNull("his own things stay open", request.refusal("recall"))
        assertNull(request.refusal("composio_search"))
        assertFalse(request.mayStudy())
    }

    @Test fun aLimitHeNeverSaidIsNotKept() {
        val request = OwnerRequest(listOf("What is the price of gold today?"))
        assertFalse(request.limit(Limit.NO_WEB, "do not search the web"))
        assertFalse(request.limit(Limit.PLAN_ONLY, "  "))
        assertNull(request.refusal("web_search"))
        assertTrue(request.limits.isEmpty())
    }

    @Test fun onlyWhatHeGaveKeepsEveryOutsideServiceOut() {
        val request = OwnerRequest(listOf("use just my table"))
        assertTrue(request.limit(Limit.GIVEN_ONLY, "just my table"))
        listOf("web_search", "read_web_page", "composio_search", "mcp_read", "council_ask", "gmail_list",
            "model_compare", "a_tool_of_tomorrow").forEach {
            assertEquals(it, OwnerRequest.OUTSIDE_CODE, request.refusal(it)) }
        listOf("arithmetic", "project_update", "read_document", OwnerRequest.NAME).forEach {
            assertNull(it, request.refusal(it)) }
    }

    @Test fun aPlanOnlyRequestReadsAndThinksButDoesNothing() {
        val request = OwnerRequest(listOf("بدي خطة بس، ما تعمل شي"))
        assertTrue(request.limit(Limit.PLAN_ONLY, "ما تعمل شي"))
        listOf("set_alarm", "project_update", "remember", "gmail_send", "screen_tap", "a_tool_of_tomorrow").forEach {
            assertEquals(it, OwnerRequest.PLAN_ONLY_CODE, request.refusal(it)) }
        listOf("web_search", "read_calendar", "think_deeply", "connect_dots", "arithmetic", OwnerRequest.NAME).forEach {
            assertNull(it, request.refusal(it)) }
    }

    @Test fun theToolTellsTheMindWhichLimitsAreHis() = runBlocking {
        val request = OwnerRequest(listOf("Compare the two offers, no web please"))
        val out = kotlinx.coroutines.withContext(request) {
            OwnerRequest.Tool().execute(JSONObject().put("goal", "a choice").put("limits", JSONArray()
                .put(JSONObject().put("kind", "no_web").put("his_words", "no web"))
                .put(JSONObject().put("kind", "plan_only").put("his_words", "only a plan"))
                .put(JSONObject().put("kind", "never_heard_of").put("his_words", "no web"))))
        }
        assertEquals("""["no_web"]""", JSONObject(out).getJSONArray("limits_kept").toString())
        assertEquals("""["plan_only"]""", JSONObject(out).getJSONArray("limits_not_in_his_words").toString())
        assertEquals(setOf(Limit.NO_WEB), request.limits.keys)
    }

    @Test fun anOrderCountsOnlyInHisWordsAndBeforeAnythingFromOutsideIsRead() {
        val r = OwnerRequest(listOf("ابحث عن موعد المباراة وذكّرني قبلها بساعة"))
        assertTrue(r.order("remind_at", "وذكرني قبلها")); assertFalse(r.order("dial", "اتصل بالنادي"))
        r.readFromOutside()
        assertFalse("a page may have asked for it", r.order("save_to_file", "ابحث عن موعد المباراة"))
        assertTrue(r.ordered("remind_at")); assertFalse(r.ordered("save_to_file"))
    }
}
