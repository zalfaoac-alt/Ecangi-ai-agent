package org.ecangi.agent.iaaa.cognitive

import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnBriefTest {
    private fun fact(slot: String, text: String, status: FactStore.Status = FactStore.Status.CONFIRMED,
        sensitive: Boolean = false) =
        FactStore.Fact("f-$slot", text, FactStore.Kind.PROFILE, 1, 1, status = status, sensitive = sensitive,
        slot = slot)

    @Test fun whatHeSaysNowAgainstWhatHeConfirmedIsFlaggedNotChosen() {
        val confirmed = listOf(fact("residence", "يسكن في بيروت"))
        val c = TurnBrief.of("أنا ساكن بجونيه", confirmed).contradictions
        assertEquals(1, c.size); assertEquals("يسكن في بيروت", c.single().stored)
        assertTrue(TurnBrief.render(TurnBrief.of("أنا ساكن بجونيه", confirmed)).contains("ask which is right"))
        assertTrue(TurnBrief.of("أنا ساكن ببيروت", confirmed).contradictions.isEmpty())      // same value
        assertTrue(TurnBrief.of("أنا ساكن بجونيه", listOf(
            fact("residence", "يسكن في بيروت", sensitive = true))).contradictions.isEmpty())
        assertTrue(TurnBrief.of("أنا ساكن بجونيه", listOf(
            fact("residence", "يسكن في بيروت", FactStore.Status.PROVISIONAL))).contradictions.isEmpty())
        // a hypothetical is not a claim
        assertTrue(TurnBrief.of("لو كنت ساكن بجونيه شو بيصير؟", confirmed).contradictions.isEmpty())
    }

    @Test fun theBriefIsAddedAsOneSystemMessage() {
        val sys = TurnBrief.attach("كمّل نفس الشي بجدول", emptyList(),
            org.json.JSONArray().put(org.json.JSONObject().put("role", "system").put("content", "x")))
        assertEquals(2, sys.length())
        val text = sys.getJSONObject(1).getString("content")
        assertTrue(text.contains("Lebanese")); assertTrue(text.contains("table"));
            assertTrue(text.contains("points back"))
    }

    @Test fun theSameValueSaidDifferentlyIsNotADisagreement() {
        val confirmed = listOf(fact("residence", "يسكن في بيروت"))
        assertTrue(TurnBrief.of("أنا ساكن ببيروت هلق", confirmed).contradictions.isEmpty())
        assertTrue(TurnBrief.of("i live in beirut", confirmed).contradictions.isEmpty())   // other script: not compared
    }
}
