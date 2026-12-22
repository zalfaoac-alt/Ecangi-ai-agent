package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.learning.Progress
import org.ecangi.agent.iaaa.learning.Suggestion
import org.ecangi.agent.iaaa.learning.SuggestionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LearningTextTest {
    private val arabic = Regex("[\\u0600-\\u06FF]")
    private fun everything(t: LearningText) = listOf(
        t.open, t.title, t.suggestions, t.noSuggestions,
        t.guesses, t.rules, t.noRules, t.approve, t.reject, t.confirm, t.drop, t.close, t.clear,
        t.clearAsk, t.cancel, t.failed, t.stale,
        t.safety, t.refused(2), t.requests(5), t.progress(Progress(null, null, 0, 0)),
        t.progress(Progress(null, 0.8, 0, 10)),
        t.progress(Progress(0.5, 0.9, 20, 20))) +
        SuggestionKind.entries.map { t.suggestion(Suggestion("id", it, "web_search", 3, 4)) } +
        listOf("MORNING", "afternoon", "evening", "night", "dial", "read_document").map(t::subject)

    @Test fun eachLanguageIsWholeAndNeverMixed() {
        val (ar, fr, en) = listOf("ar", "fr", "xx").map { everything(LearningText(it)) }
        ar.forEach { assertTrue(it, arabic.containsMatchIn(it)) }
        (fr + en).forEach { assertFalse(it, arabic.containsMatchIn(it) || it.isBlank()) }
        assertEquals("Advanced Learning", en[1])
        assertEquals("Apprentissage avancé", fr[1])
    }

    @Test fun theEvidenceIsAlwaysShownAndAnUnknownToolKeepsItsOwnName() {
        for (lang in listOf("ar", "fr", "en")) for (kind in SuggestionKind.entries) {
            val line = LearningText(lang).suggestion(Suggestion("id", kind, "new_tool", 7, 9))
            assertTrue(line, line.contains("7") && line.contains("9") && line.contains("new_tool"))
        }
        assertTrue(LearningText("en").progress(Progress(0.5, 0.9, 20, 20)).let { "90%" in it && "50%" in it })
        assertFalse(LearningText("en").progress(Progress(0.5, null, 20, 3)).contains("%"))
    }
}
