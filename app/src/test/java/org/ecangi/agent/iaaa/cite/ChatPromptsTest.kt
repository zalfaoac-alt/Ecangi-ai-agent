package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatPromptsTest {
    @Test fun systemPromptCarriesRulesCapabilitiesAndFormat() {
        val p = ChatPrompts.system("CAPS-LINE", "2026-11-23", "Asia/Beirut")
        assertTrue(p.contains("Today's date is 2026-11-23. Device timezone: Asia/Beirut."))
        assertTrue(p.contains("CAPS-LINE"))
        assertTrue(p.contains("Never search for small talk."))
        assertTrue(p.contains("in the language of the user's latest message"))
        assertTrue(p.contains("{\"mode\":\"chat\",\"answer\":\"...\",\"citations\":[]}"))
        assertTrue(p.contains("sourceIds from earlier messages are not valid in this request."))
        assertFalse(p.contains("MUST be ONLY a JSON array"))
        assertTrue(p.contains("You are Eagle"))
        assertTrue(p.contains("When the user calls you by this name"))
        assertTrue(p.contains("Follow exactly any format the user asks for"))
        assertTrue(p.contains("GitHub pipe table"))
        assertTrue(p.contains("put the marker inside the cell"))
        assertTrue(p.contains("cite all of them, for example [1][2]"))
        assertTrue(p.contains("state the year of every figure"))
        assertTrue(p.contains("Always research factual requests"))
        assertTrue(p.contains("Research again when a question is repeated or corrected"))
        assertTrue(p.contains("never invent a past conversation"))
        assertTrue(p.contains("one verbatim supporting quote per figure"))
        assertTrue(p.contains("Each factual table cell must have its own citation marker"))
        assertTrue(p.contains("Do not end with a question or offer"))
        assertTrue(p.contains("Never ask permission to research"))
        assertTrue(p.contains("call remember in the same turn with a short key and the exact fact"))
        assertTrue(p.contains("without a successful remember result"))
        assertTrue(p.contains("call recall first"))
    }
}
