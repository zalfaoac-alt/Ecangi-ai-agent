package org.ecangi.agent.iaaa.cite

import kotlinx.coroutines.CancellationException
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.completePlainTextOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * R1 deep analysis. The method lives in the system prompt (plan, primary sources, computed figures,
 * structured report with labelled hypotheses); this object adds the independent critic: one extra
 * model call, without tools, that attacks a long research report before the single revision round.
 * The revision still goes through the normal citation verifier, and a worse revision is discarded.
 */
object DeepAnalysis {
    /** A report long enough to deserve a critic: many checkable sentences or a long text. */
    const val MIN_FACTUAL = 10
    const val MIN_CHARS = 2500
    private const val MAX_POINTS = 5

    const val METHOD = """DEEP ANALYSIS (when the owner asks you to study, analyse, assess, compare and recommend, plan a strategy, or decide):
1. Plan first: split the request into 3-6 sub-questions and research each one; run at least one search for evidence against the obvious answer.
2. Prefer primary sources; note each figure's date and any contradiction between sources.
3. Compute growth rates, shares, ratios and per-person figures with the arithmetic tool.
4. Structure the answer with short headings in the owner's language: Summary (the direct answer first); Evidence (cited); Analysis (drivers, second-order effects, what would change the conclusion); New angles (1-3 non-obvious insights, each explicitly labelled as a hypothesis with its confidence low/medium/high and how to test it); Gaps (what could not be verified).
5. Never present a hypothesis or an estimate as an established fact.
6. Treat a zero, a 0.0% or an empty table cell as possibly missing data, never as evidence of a change, unless the source says so in words."""

    internal const val SUPPLIED_METHOD = """DEEP ANALYSIS WITH SUPPLIED EVIDENCE:
1. Divide the request into the questions the supplied material can answer.
2. Anchor each important conclusion in the relevant row, column, statement or value. Keep unlike units and periods distinct.
3. Compute derived figures with the calculator. Treat blank cells and unexplained zeros as uncertain.
4. Give the summary first, followed by evidence, reasoning and gaps. Separate hypotheses from conclusions.
5. If the evidence is missing or insufficient, state the gap or ask for the missing material. Stay within the supplied evidence."""

    private val DEEP = Regex("(?i)\\b(analy[sz]e|analysis|assess|evaluate|study|in[- ]depth|deep dive|strategy|" +
        "should i|recommend|pros and cons|report on|étudie|étude|évalue|stratégie|en profondeur|dois-je|recommand)" +
        "|(?:ادرس|حلّل|حلل|تحليل|قيّم|دراسة|تقرير|استراتيجية|بعمق|معمّق|أنصح|توصي|إيجابيات وسلبيات)")

    /** External deep research and its independent critic only run on an open evidence scope. */
    fun isDeep(question: String): Boolean = DEEP.containsMatchIn(question) &&
        EvidenceScope.resolve(question) != EvidenceScope.SUPPLIED

    /** Closed-evidence analysis retains the method without entering the external engine. */
    fun systemFor(question: String, base: JSONArray): JSONArray {
        if (!DEEP.containsMatchIn(question)) return base
        val method = if (EvidenceScope.resolve(question) == EvidenceScope.SUPPLIED) SUPPLIED_METHOD else METHOD
        return JSONArray(base.toString()).put(JSONObject().put("role", "system").put("content", method))
    }

    fun needsCritic(answer: String, factualCount: Int): Boolean =
        factualCount >= MIN_FACTUAL || answer.length >= MIN_CHARS

    internal fun criticMessages(answer: String): JSONArray = JSONArray()
        .put(JSONObject().put("role", "system").put("content",
            "You are a demanding, independent reviewer of a research report. List at most $MAX_POINTS concrete " +
                "weaknesses, one per line starting with '- ': unsupported leaps, missing counter-evidence or " +
                "alternative explanations, missing second-order effects, figures that should be computed, " +
                "conventional conclusions the evidence does not force, hypotheses presented as facts, zeros or empty " +
                "table cells read as real changes. " +
                "Write in English. If the report has no serious weakness, reply exactly NONE."))
        .put(JSONObject().put("role", "user").put("content", "Report:\n" + answer.take(12_000)))

    /** Keeps only the critic's bullet lines; null when there is nothing to fix. */
    internal fun points(reply: String?): List<String>? {
        val text = reply?.trim().orEmpty()
        if (text.isEmpty() || text.equals("NONE", ignoreCase = true)) return null
        val lines = text.lines().map { it.trim() }.filter { it.startsWith("- ") }.take(MAX_POINTS)
        return lines.ifEmpty { null }
    }

    /** One critic call; any failure (network, quota) simply means no critique, never a failed answer. */
    suspend fun critique(provider: LLMProvider, answer: String): String? {
        val reply = try {
            provider.complete(criticMessages(answer), JSONArray(), "none").completePlainTextOrNull()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        val lines = points(reply) ?: return null
        return "An independent reviewer found these weaknesses in your analysis. Address each one: research " +
            "further where needed, keep every verified citation, and label hypotheses as hypotheses:\n" +
            lines.joinToString("\n") + "\nNever mention this review, a reviewer or a critic in the answer. " +
            "Answer with the same JSON envelope."
    }
}
