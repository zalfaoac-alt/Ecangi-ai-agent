package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.deepmemory.ThreadLedger.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnNotesTest {
    private val card = Card("t1", "شقة", "", 1, listOf(Line("l1", Kind.OPEN, "كم السعر؟", "c")), mapOf("c" to 1L))
    private fun topic(lines: String, id: String = "t1", question: String = "قررت الطابق الثاني") =
        TurnNotes.topic("""{"memory":[],"topic":{"id":"$id","title":"شقة","lines":[$lines]}}""", question, listOf(card))

    @Test fun theNoteAddsChangesAndSettles() {
        val n = topic("""{"op":"add","kind":"decision","text":"الطابق الثاني","his_words":"قررت الطابق الثاني"},
            {"op":"settle","id":"l1"},{"op":"change","id":"nope","text":"x"},{"op":"add","kind":"settled","text":"السعر 900 للمتر"}""")!!
        assertEquals("t1", n.topic); assertEquals(setOf("l1"), n.settle); assertTrue(n.change.isEmpty())
        assertEquals(listOf(Kind.DECISION to "الطابق الثاني", Kind.SETTLED to "السعر 900 للمتر"), n.add)
    }

    @Test fun nobodyDecidesOrCorrectsInHisPlace() {
        assertNull(topic("""{"op":"add","kind":"decision","text":"وافق على الدفع","his_words":"أوافق على الدفع"}"""))
        assertNull(topic("""{"op":"add","kind":"correction","text":"السعر 5"}"""))
        assertNull(topic("""{"op":"add","kind":"settled","text":"كلمة السر: Abc12345"}"""))
    }

    @Test fun anUnknownTopicIsANewOneAndNoiseIsNothing() {
        assertNull(topic("""{"op":"add","kind":"goal","text":"شراء"}""", id = "new")!!.topic)
        assertNull(TurnNotes.topic("""{"memory":[]}""", "q", listOf(card))); assertNull(TurnNotes.topic("no json", "q", listOf(card)))
    }

    @Test fun theRequestCarriesTheCardTheReplyAndKeepsThemApart() {
        val user = TurnNotes.messages(TurnNotes.Exchange("والسعر؟", "السعر 900", listOf("أريد شقة")), emptyList(),
            "2027-01-01", listOf(card), "c").getJSONObject(1).getString("content")
        listOf("[line:l1", "السعر 900", "أريد شقة", "never a source of facts about him").forEach {
            assertTrue(it, user.contains(it)) }
    }
}
