package org.ecangi.agent.iaaa.tools

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/** Audit CLAUDE-AUD-05: with no dialog, the owner's own sentence is kept with the saved fact. */
class RememberOwnWordsTest {
    private fun memory() = SovereignMemory(MemoryStore(Files.createTempDirectory("mem").resolve("m.json").toFile()))

    @Test fun hisOwnSentenceIsStoredWithAParaphrasedFact() = runBlocking {
        val m = memory()
        val tool = RememberNativeTool(m)
        withContext(PhoneIntents.Owner("تذكّر أن سيارة أختي حمراء")) {
            tool.execute(JSONObject().put("key", "car").put("value", "my car is red"))
        }
        val saved = m.recall("car").single().value
        assertTrue(saved.startsWith("my car is red"))
        assertTrue(saved.contains("[owner said: «تذكّر أن سيارة أختي حمراء»]"))
    }

    @Test fun nothingIsAddedWhenTheFactIsHisSentenceOrNoOwnerMessage() = runBlocking {
        val m = memory()
        val tool = RememberNativeTool(m)
        withContext(PhoneIntents.Owner("لوني المفضل أزرق")) {
            tool.execute(JSONObject().put("key", "color").put("value", "لوني المفضل أزرق"))
        }
        tool.execute(JSONObject().put("key", "plate").put("value", "123"))
        assertEquals("لوني المفضل أزرق", m.recall("color").single().value)
        assertEquals("123", m.recall("plate").single().value)
    }

    /** Brain layer 2: the names a fact links are kept with it, so connect_dots can follow them. */
    @Test fun theNamesAFactIsAboutAreKeptWithIt() = runBlocking {
        val m = memory()
        RememberNativeTool(m).execute(JSONObject().put("key", "brother").put("value", "Sami works at Acme")
            .put("about", org.json.JSONArray().put("Sami").put("Acme").put("Sami").put(" ")))
        assertTrue(m.recall("brother").single().value.endsWith("[about: Sami; Acme]"))
    }
}
