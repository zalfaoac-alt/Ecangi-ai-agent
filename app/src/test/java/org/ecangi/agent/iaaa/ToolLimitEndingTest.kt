package org.ecangi.agent.iaaa

import org.junit.Assert.assertEquals
import org.junit.Test

class ToolLimitEndingTest {
    @Test fun arabicLanguage() = assertEquals("ar", ToolLimitEnding.languageOf("ما عدد سكان لبنان؟"))
    @Test fun englishLanguage() = assertEquals("en", ToolLimitEnding.languageOf("What is the population of Lebanon?"))
    @Test fun frenchLanguage() = assertEquals("fr", ToolLimitEnding.languageOf("Quelle est la population du Liban ?"))
    @Test fun englishHeader() =
        assertEquals("Partial research only (%s). The following are unverified source extracts, not a final answer.",
        ToolLimitEnding.fallbackHeader("en"))
    @Test fun arabicHeader() =
        assertEquals("بحث جزئي فقط (%s). ما يلي مقتطفات غير متحقق منها من المصادر، وليس جوابًا نهائيًا.",
        ToolLimitEnding.fallbackHeader("ar"))
    @Test fun frenchHeader() =
        assertEquals("Recherche partielle uniquement (%s). Les extraits de sources suivants ne sont pas vérifiés et " +
            "ne constituent pas une réponse finale.", ToolLimitEnding.fallbackHeader("fr"))

    @Test fun preservesExtracts() {
        val records = listOf(
            ToolExecutionRecord("1", "web_search", true, """{"results":[{"title":"Example","url":"https://example.org"}]}"""),
            ToolExecutionRecord("2", "read_web_page", true, """{"title":"Page title","url":"https://example.org","text":"Original excerpt"}"""),
            ToolExecutionRecord("3", "read_web_page", false, "{}")
        )
        val permissions = mapOf("web_search" to ToolPermission.READ_ONLY, "read_web_page" to ToolPermission.READ_ONLY)
        val answer = ToolLimitEnding.partialAnswer(records, 2, "limit", permissions, "en")
        assertEquals("Partial research only (limit). The following are unverified source extracts, not a final answer.\n\n- Example: https://example.org\n\nPage: Page title\nSource: https://example.org\nExtract (unverified): Original excerpt", answer.text)
        assertEquals(records, answer.toolResults)
        assertEquals(2, answer.modelRounds)
    }
    @Test fun emptyEvidenceUnchanged() {
        assertEquals("Partial research only (limit). The following are unverified source extracts, not a final " +
            "answer. No usable research results were retrieved. Please retry with a narrower query.",
            ToolLimitEnding.partialAnswer(emptyList(), 1, "limit", emptyMap(), "en").text)
    }

    @Test fun theWholeEndingIsInTheLanguageOfTheQuestion() {
        val records = listOf(ToolExecutionRecord("1", "read_web_page", true,
            """{"url":"https://example.org/a","title":"عنوان","text":"نص"}"""))
        val rights = mapOf("read_web_page" to ToolPermission.READ_ONLY)
        val arabic = ToolLimitEnding.partialAnswer(records, 1, "الحد", rights, "ar").text
        org.junit.Assert.assertTrue(arabic, "المصدر: https://example.org/a" in arabic && "مقتطف" in arabic)
        org.junit.Assert.assertFalse(arabic, "Source" in arabic || "Page" in arabic || "Extract" in arabic)
        val none = ToolLimitEnding.partialAnswer(emptyList(), 1, "Research reached its tool-round limit", rights, "ar")
            .text
        org.junit.Assert.assertTrue(none, "بلغ البحث حده" in none && "Research" !in none)
        org.junit.Assert.assertFalse(none, "No usable" in none)
        org.junit.Assert.assertTrue("Aucun résultat" in ToolLimitEnding.partialAnswer(emptyList(), 1, "x", rights, "fr")
            .text)
    }
}
