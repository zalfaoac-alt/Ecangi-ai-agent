package org.ecangi.agent.iaaa.cite

/** Decides how a chat reply is shown. Raw JSON is never shown to the user. */
object ChatAnswerAssembler {
    sealed interface Outcome {
        data class Verified(val result: CitedAnswerVerifier.Result) : Outcome
        /** Old JSON claims array: handled by the existing AnswerSourceFlow path, unchanged. */
        data class Legacy(val raw: String) : Outcome
        data class Failed(val code: String) : Outcome
    }

    fun assemble(
        raw: String,
        toolsUsed: Boolean,
        quoteCheck: CitedAnswerVerifier.QuoteCheck,
        computedNumbers: Set<String> = emptySet(),
        calculations: Map<String, List<String>> = emptyMap()
    ): Outcome {
        val text = raw.trim()
        if (text.isEmpty()) return Outcome.Failed("empty_response")
        if (AnswerEnvelopeParser.isLegacyClaimsArray(text)) return Outcome.Legacy(text)
        return when (val parsed = AnswerEnvelopeParser.parse(text)) {
            is AnswerEnvelopeParser.Parsed.Ok -> Outcome.Verified(CitedAnswerVerifier.verify(
                parsed.envelope.mode, toolsUsed, parsed.envelope.answer, parsed.envelope.citations,
                quoteCheck, computedNumbers, calculations = calculations))
            is AnswerEnvelopeParser.Parsed.Invalid ->
                if (AnswerEnvelopeParser.looksLikeEnvelope(text)) Outcome.Failed(parsed.reason)
                // Plain prose: shown like any assistant reply; research rules still flag uncited numbers.
                else Outcome.Verified(CitedAnswerVerifier.verify(
                    CitedAnswerVerifier.Mode.CHAT, toolsUsed, text, emptyList(), quoteCheck, computedNumbers, calculations = calculations))
        }
    }
}
