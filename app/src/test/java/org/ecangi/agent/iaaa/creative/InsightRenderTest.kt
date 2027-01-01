package org.ecangi.agent.iaaa.creative

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class InsightRenderTest {
    private val item = InsightItem("Subscription box", "mech", "why",
        listOf(EvidenceRef("S1", null, "https://a.example", 1_800_000_000_000L,
        Stance.SUPPORTS, "a quote", "QUOTE_FOUND_IN_PAGE_READ")), "step", "risk", PreMortem("risk", "step", "none"),
        PriorArt.NOT_FOUND_IN_SEARCH_SCOPE, ClaimKind.HYPOTHESIS, emptyList(), listOf("deepseek"), 2, 2)
    private fun outcome(status: Status) = InsightOutcome(status, false, null, listOf(item), emptyList(), emptyList(),
        listOf(ProviderRecord("deepseek", "OK", 1), ProviderRecord("gemini", "FAILED", 0, "timeout")),
        listOf(Retrieved("S1", "https://a.example", "a.example", "t", 1_800_000_000_000L, Basis.PAGE_READ, "x")),
        listOf("a limit"), Usage(2, 5, 2, 2), emptyList())

    @Test fun timesAreEnglishAmPmInEveryLanguageAndNoNoveltyIsClaimed() {
        for (lang in listOf("ar", "en", "fr")) {
            val text = InsightRender.render(outcome(Status.PARTIAL), lang, ZoneId.of("UTC"))
            assertTrue(lang, Regex("\\d{4}-\\d{2}-\\d{2} \\d{1,2}:\\d{2} (AM|PM)").containsMatchIn(text))
            assertTrue(lang, text.contains("Subscription box") && text.contains("https://a.example"))
            assertFalse(lang, text.contains("%"))
        }
    }

    @Test fun failedProvidersAndLimitsAreShownNotHidden() {
        val text = InsightRender.render(outcome(Status.PARTIAL), "en", ZoneId.of("UTC"))
        assertTrue(text.contains("gemini") && text.contains("a limit"))
        assertTrue(text, text.contains("took part: deepseek\n") && text.contains("- gemini: FAILED"))
    }
}
