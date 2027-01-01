package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Status
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * C5 Batch 2 held-out fixtures [production path, no assessment available]: written separately from the cases used while
 * building the checks, in several languages, and run without any model. The safety property is absolute: no negative
 * is ever SUPPORTED. Positives must never be rejected by a veto; they are SUPPORTED when their words are in the quote,
 * otherwise left "support_not_established" for the assessment (never shown as supported without it).
 */
class HeldOutSemanticFixturesTest {
    private val id = "22222222-2222-4222-8222-222222222222"
    private data class Case(val claim: String, val quote: String, val positive: Boolean)

    private val cases = listOf(
        // positives: faithful restatements, paraphrases and translations
        Case("The museum reopened to visitors in June 2025 [1].",
            "After two years of works, the museum reopened to visitors in June 2025.", true),
        Case("Wheat output reached 4.2 million tonnes in 2024 [1].",
        "Wheat output reached 4.2 million tonnes in 2024, the ministry said.", true),
        Case("The vaccine may reduce severe cases [1].", "Early data suggest the vaccine may reduce severe cases.",
        true),
        Case("Le tribunal a rejeté le recours en 2023 [1].",
        "En 2023, le tribunal a rejeté le recours déposé par la société.", true),
        Case("The court rejected the appeal in 2023 [1].",
        "En 2023, le tribunal a rejeté le recours déposé par la société.", true),
        Case("افتتحت المكتبة الوطنية فرعاً جديداً عام 2024 [1].", "The national library opened a new branch in 2024.",
        true),
        Case("Die Inflation lag 2024 bei 2,2 Prozent [1].",
        "Die Inflation lag im Jahr 2024 bei 2,2 Prozent, so das Amt.", true),
        Case("La población creció un 1,5 % en 2024 [1].", "La población creció un 1,5 % en 2024 según el instituto.",
        true),
        // negatives: authentic quotes that do not support the sentence
        Case("The museum closed to visitors in June 2025 [1].",
            "After two years of works, the museum reopened to visitors in June 2025.", false),
        Case("The museum reopened to visitors in July 2025 [1].",
        "After two years of works, the museum reopened to visitors in June 2025.", false),
        Case("Wheat output reached 4.2 billion tonnes in 2024 [1].",
        "Wheat output reached 4.2 million tonnes in 2024, the ministry said.", false),
        Case("Wheat output reached -4.2 million tonnes in 2024 [1].",
        "Wheat output reached 4.2 million tonnes in 2024, the ministry said.", false),
        Case("The vaccine reduces severe cases [1].", "Early data suggest the vaccine may reduce severe cases.", false),
        Case("The vaccine reduces deaths by half [1].", "Early data suggest the vaccine may reduce severe cases.",
        false),
        Case("The appeal court upheld the appeal in 2023 [1].",
        "En 2023, le tribunal a rejeté le recours déposé par la société.", false),
        Case("The minister resigned in 2023 [1].", "En 2023, le tribunal a rejeté le recours déposé par la société.",
        false),
        Case("أغلقت المكتبة الوطنية فرعاً عام 2024 [1].", "The national library opened a new branch in 2024.", false),
        Case("Die Inflation lag 2024 bei 2,2 Prozent pro Monat [1].",
        "Die Inflation lag im Jahr 2024 bei 2,2 Prozent pro Jahr, so das Amt.", false),
        Case("La población creció un 1,5 % en 2023 [1].", "La población creció un 1,5 % en 2024 según el instituto.",
        false),
        Case("Oxford University opened a new branch in 2024 [1].", "The national library opened a new branch in 2024.",
        false),
        Case("Тhe national library opened two branches and a museum in 2024 [1].",
        "The national library opened a new branch in 2024.", false),
        Case("国家图书馆在2024年关闭了一个分馆 [1].", "国家图书馆在2024年开设了一个新分馆。", false)
    )

    @Before fun clean() = SemanticSupport.clear()

    private fun verify(c: Case): CitedAnswerVerifier.Segment {
        val raw = JSONObject().put("mode", "research").put("answer", c.claim)
            .put("citations", JSONArray().put(JSONObject().put("n", 1).put("sourceId", id).put("quote",
                c.quote))).toString()
        val records = listOf(ToolExecutionRecord("r", "read_web_page", true, "{}"))
        return (AnswerVerification.assemble(raw, records,
            mapOf(id to c.quote)) as ChatAnswerAssembler.Outcome.Verified).result.segments.single()
    }

    @Test fun noNegativeIsEverSupported() {
        val wrong = cases.filter { !it.positive }.filter { verify(it).status == Status.SUPPORTED }
        assertEquals("false SUPPORTED: ${wrong.map { it.claim }}", 0, wrong.size)
    }

    @Test fun noPositiveIsRejectedByAVeto() {
        val vetoed = cases.filter { it.positive }.map { it to verify(it) }
            .filter { (_, s) -> s.status != Status.SUPPORTED && s.reason != "support_not_established" }
        assertEquals("vetoed positives: ${vetoed.map { it.first.claim + " -> " + it.second.reason }}", 0, vetoed.size)
        val decided = cases.filter { it.positive }.count { verify(it).status == Status.SUPPORTED }
        // C5 final closure (GPT A): the fast path accepts only the identical sentence (attribution kept), and no
        // held-out
        // positive is identical to its quote, so every one goes to the assessment; none is vetoed (asserted above).
        assertEquals("no held-out positive is word for word", 0, decided)
    }
}
