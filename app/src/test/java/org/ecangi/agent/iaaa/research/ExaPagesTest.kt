package org.ecangi.agent.iaaa.research

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.SourceLedger
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExaPagesTest {
    private val longText = "Installed solar capacity reached 1,081 MW at the end of 2024. ".repeat(5)

    @Test fun requestFollowsExaDocumentation() {
        val body = JSONObject(ExaPages.body("lebanon solar", 3, 8000))
        assertEquals("lebanon solar", body.getString("query"))
        assertEquals("auto", body.getString("type"))
        assertEquals(3, body.getInt("numResults"))
        assertEquals(8000, body.getJSONObject("contents").getJSONObject("text").getInt("maxCharacters"))
    }

    @Test fun onlyHttpsResultsWithRealTextAreKept() {
        val raw = """{"results":[{"url":"https://www.irena.org/a","title":"IRENA","text":"$longText"},
            {"url":"http://insecure.org/b","title":"x","text":"$longText"},{"url":"https://short.org","text":"tiny"}]}"""
        val hits = ExaPages.parse(raw)
        assertEquals(listOf("https://www.irena.org/a"), hits.map { it.url })
    }

    @Test fun hitIsRecordedWithASourceIdLikeAPageRead() {
        val dir = createTempDir()
        val exa = ExaPages({ "k" }, SourceLedger(dir))
        val out = JSONObject(exa.record(ExaPages.Hit("https://www.irena.org/a", "IRENA", longText))!!)
        assertTrue(out.getBoolean("success"))
        assertTrue(out.getString("sourceId").matches(Regex("[0-9a-f-]{36}")))
        assertEquals(longText.trim(), out.getString("text").trim())
        assertEquals(64, ExaPages.sha256("x").length)
    }

    @Test fun noKeyMeansNoSearch() = runBlocking {
        val exa = ExaPages({ " " }, SourceLedger(createTempDir()))
        assertFalse(exa.enabled)
        assertNull(exa.search("q", 3))
    }
}
