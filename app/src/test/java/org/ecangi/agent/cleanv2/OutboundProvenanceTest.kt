package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OutboundProvenanceTest {
    private val owner = PhoneIntents.Owner("ask the council how far the moon is")

    @Test fun wordsTheOwnerNeverWroteAreNamed() {
        val note = OutboundProvenance.note("how far the moon is, and does Acmecorp know", owner)
        assertTrue(note, note.contains("not from your messages") && note.contains("acmecorp"))
        assertFalse(note, note.contains("moon,"))
        assertTrue(note, note.contains("not a privacy check"))
    }

    @Test fun aQuestionMadeOfTheOwnersOwnWordsSaysSo() {
        val note = OutboundProvenance.note("how far the moon is", owner)
        assertTrue(note.contains("Every longer word is in your own messages"))
    }

    @Test fun anUnknownOwnerIsAdmittedNotGuessed() {
        assertTrue(OutboundProvenance.note("anything at all", null).contains("unknown"))
    }

    @Test fun theOutgoingTextIsTakenFromTheRightArgument() {
        assertEquals("q?", OutboundProvenance.outgoing("council_ask", JSONObject().put("question", "q?")))
        assertEquals("find tools", OutboundProvenance.outgoing("mcp_discover", JSONObject().put("query", "find tools")))
        val inner = JSONObject().put("a", "one").put("b", JSONArray().put("two"))
        val nested = JSONObject().put("arguments", inner)
        assertTrue(OutboundProvenance.outgoing("mcp_act", nested)!!.let { it.contains("one") && it.contains("two") })
        assertNull(OutboundProvenance.outgoing("recall", JSONObject()))
        assertFalse(OutboundProvenance.applies("web_search"))
    }
}
