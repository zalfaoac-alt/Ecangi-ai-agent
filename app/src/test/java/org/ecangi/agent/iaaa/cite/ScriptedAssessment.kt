package org.ecangi.agent.iaaa.cite

/**
 * Test support (C5 Batch 2): stands in for SemanticJudge's verdict, so the tests of the citation and number layers can
 * state "an assessment found that the quotes state this sentence" explicitly. It never decides a number, a quote or a
 * veto; those still run as in production. Production verdicts come only from SemanticJudge.
 */
internal fun CitedAnswerVerifier.QuoteCheck.withAssessment(
    verdict: SemanticSupport.Verdict? = SemanticSupport.Verdict.SUPPORTED
): CitedAnswerVerifier.QuoteCheck {
    val base = this
    return object : CitedAnswerVerifier.QuoteCheck {
        override fun reasonOrNull(sourceId: String, quote: String) = base.reasonOrNull(sourceId, quote)
        override fun sourceFor(quote: String) = base.sourceFor(quote)
        override fun expand(sourceId: String, quote: String) = base.expand(sourceId, quote)
        override fun pageNumbers(sourceId: String) = base.pageNumbers(sourceId)
        override fun pageText(sourceId: String) = base.pageText(sourceId)
        override fun declaredYears(sourceId: String) = base.declaredYears(sourceId)
        // As the judge answers: uncited prose is analysis or fact, never "supported"; cited sentences take the verdict.
        override fun assessment(claim: String, quotes: List<String>) =
            if (quotes.isEmpty() && verdict == SemanticSupport.Verdict.SUPPORTED) SemanticSupport.Verdict.ANALYSIS else
                verdict
    }
}

/**
 * Test support (C5 Batch 2): runs the production SemanticJudge on [text] with a scripted provider that answers
 * "supported" for every cited sentence still needing an assessment and "analysis" for uncited prose, as a model that
 * agrees would. Used by tests of other layers (reply, history, review, telemetry) that predate positive support.
 */
internal fun assessAllAsStated(text: String, records: List<org.ecangi.agent.iaaa.ToolExecutionRecord>): Int =
    kotlinx.coroutines.runBlocking { assessAllAsStatedNow(text, records) }

/** The same, inside the caller's coroutine (keeps its turn context element). */
internal suspend fun assessAllAsStatedNow(text: String, records: List<org.ecangi.agent.iaaa.ToolExecutionRecord>): Int =
    run {
        SemanticJudge.assess(object : org.ecangi.agent.iaaa.LLMProvider {
            override suspend fun complete(messages: org.json.JSONArray, tools: org.json.JSONArray,
                toolChoice: String): org.ecangi.agent.iaaa.ModelTurn {
                val prompt = messages.getJSONObject(messages.length() - 1).getString("content")
                val items = Regex("\\[(\\d+)] SENTENCE: .*\\n(\\s+(WITHOUT evidence|EVIDENCE))").findAll(prompt).map {
                    org.json.JSONObject().put("i", it.groupValues[1].toInt())
                        .put("verdict", if (it.groupValues[3] == "WITHOUT evidence") "analysis" else "supported")
                }.toList()
                return org.ecangi.agent.iaaa.ModelTurn(org.json.JSONObject().put("items",
                    org.json.JSONArray(items)).toString())
            }
        }, text, records)
    }
