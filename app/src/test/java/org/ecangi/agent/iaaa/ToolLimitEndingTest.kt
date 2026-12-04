package org.ecangi.agent.iaaa

import org.junit.Assert.assertEquals
import org.junit.Test

class ToolLimitEndingTest {
    @Test fun modelGetsClearDenialAndWholeBoundedDocumentReceipt() {
        val spoken = ToolLimitEnding.forModel("compose_message", "APPROVAL_REQUIRED_OR_DENIED", 8000, "أرسل مسودة")
        org.junit.Assert.assertEquals("لم يُنفّذ الإجراء لأن الموافقة لم تُمنح.", spoken)
        val bounded = "x".repeat(8001) + "coverage"
        org.junit.Assert.assertEquals(bounded, ToolLimitEnding.forModel("read_document", bounded, 8000, "read it"))
        org.junit.Assert.assertEquals(8000, ToolLimitEnding.forModel("other", bounded, 8000, "read it").length)
    }

    @Test fun arabicLanguage() = assertEquals("ar", ToolLimitEnding.languageOf("ما عدد سكان لبنان؟"))
    @Test fun englishLanguage() = assertEquals("en", ToolLimitEnding.languageOf("What is the population of Lebanon?"))
    @Test fun frenchLanguage() = assertEquals("fr", ToolLimitEnding.languageOf("Quelle est la population du Liban ?"))
    @Test fun englishHeader() = assertEquals("Partial research only (%s). The following are unverified source extracts, not a final answer.", ToolLimitEnding.fallbackHeader("en"))
    @Test fun arabicHeader() = assertEquals("بحث جزئي فقط (%s). ما يلي مقتطفات غير متحقق منها من المصادر، وليس جوابًا نهائيًا.", ToolLimitEnding.fallbackHeader("ar"))
    @Test fun frenchHeader() = assertEquals("Recherche partielle uniquement (%s). Les extraits de sources suivants ne sont pas vérifiés et ne constituent pas une réponse finale.", ToolLimitEnding.fallbackHeader("fr"))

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
        assertEquals("Partial research only (limit). The following are unverified source extracts, not a final answer. No usable research results were retrieved. Please retry with a narrower query.", ToolLimitEnding.partialAnswer(emptyList(), 1, "limit", emptyMap(), "en").text)
    }
}
