package org.ecangi.agent.iaaa.governance

import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.ecangi.agent.iaaa.governance.Reidentification.Clue
import org.ecangi.agent.iaaa.governance.Reidentification.Risk
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** PRC-17: what still points to him is found from his own facts, in any form of the letters, and never from a part of
 * a word. */
class ReidentificationTest {
    private fun fact(slot: String, text: String, trashed: Boolean = false) =
        FactStore.Fact(slot + text, text, FactStore.Kind.PROFILE, 1, 1, trashed = trashed, slot = slot)

    private val facts = listOf(fact("name", "الاسم: ليلى حداد"), fact("residence", "السكن: زحلة"),
        fact("job", "Work: architect"),
        fact("family:sister", "الأخت: رنا"), fact("", "يحب القهوة"))

    private fun left(text: String) = Reidentification.left(listOf(text), facts)

    @Test fun hisNameHomeWorkAndFamilyAreSeen() {
        assertEquals(setOf(Clue.NAME), left("اكتب رسالة باسم ليلي"))
        assertEquals(setOf(Clue.HOME, Clue.WORK), left("An architect living in زحله"))
        assertEquals(setOf(Clue.FAMILY), left("هدية لرنا؟ أقصد رنا"))
        assertEquals(setOf(Clue.PRIVATE_MATTER), left("ما علاج السكري؟ عندي سكري"))
    }

    @Test fun aPartOfAWordOrAnUnrelatedFactIsNoClue() {
        assertEquals(emptySet<Clue>(), left("architecture and ليلية"))
        assertEquals(emptySet<Clue>(), left("القهوة"))
        assertEquals(emptySet<Clue>(), Reidentification.left(listOf("ليلى"),
            listOf(fact("name", "الاسم: ليلى", trashed = true))))
    }

    @Test fun theRulesOfEagleAreNotHisWords() {
        fun message(role: String, words: String) = JSONObject().put("role", role).put("content", words)
        val sent = JSONArray().put(message("system", "salary and debt rules")).put(message("user", "hello"))
        assertEquals(emptySet<Clue>(), Reidentification.left(sent))
        assertEquals(setOf(Clue.PRIVATE_MATTER), Reidentification.left(sent.put(message("user", "my salary"))))
    }

    @Test fun aNameOrTwoThingsTogetherIsHigh() {
        assertEquals(Risk.LOW, Reidentification.risk(emptySet()))
        assertEquals(Risk.MEDIUM, Reidentification.risk(setOf(Clue.WORK)))
        assertEquals(Risk.HIGH, Reidentification.risk(setOf(Clue.WORK, Clue.HOME)))
        assertEquals(Risk.HIGH, Reidentification.risk(setOf(Clue.NAME)))
        assertEquals("not looked at is not low", Risk.HIGH, Reidentification.risk(setOf(Clue.UNKNOWN)))
    }
}
