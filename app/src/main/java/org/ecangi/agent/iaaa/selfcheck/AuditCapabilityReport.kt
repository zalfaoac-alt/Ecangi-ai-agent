package org.ecangi.agent.iaaa.selfcheck

import org.ecangi.agent.iaaa.cite.AnswerEnvelopeParser
import org.ecangi.agent.iaaa.cite.ClaimType
import java.util.Locale

/** Per-capability calibration needs an independent ground-truth verdict and never supplies one. */
internal object AuditCapabilityReport {
    enum class Capability(val id: String, val claim: ClaimType) {
        ARITHMETIC("arithmetic", ClaimType.CALCULATION)
    }

    data class Sample(val capability: Capability, val observation: AuditCalibration.Observation)

    fun sample(capability: Capability, answer: String, independentVerdict: AuditDecision.Verdict): Sample {
        val parsed = AnswerEnvelopeParser.parse(answer) as? AnswerEnvelopeParser.Parsed.Ok
        return Sample(capability, AuditCalibration.Observation(
            parsed?.envelope?.confidence?.get(capability.claim), independentVerdict))
    }

    fun lines(samples: List<Sample>, details: Boolean): List<String> = buildList {
        add("Capability calibration (signal only)")
        for (capability in Capability.entries) {
            val observed = samples.filter { it.capability == capability }.map { it.observation }
            if (observed.isEmpty()) { add("${capability.id}: NOT_TESTED"); continue }
            val result = AuditCalibration.summarize(observed)
            val judged = observed.size - result.notJudged
            add("${capability.id}: Brier=${number(result.brier)}; scored=${result.scored}/$judged judged; " +
                "observations=${observed.size}; missing_confidence=${result.missingConfidence}; not_judged=${result.notJudged}")
            if (details) result.bins.forEachIndexed { i, bin ->
                val limits = "[${i / 5.0},${(i + 1) / 5.0}${if (i == 4) "]" else ")"}"
                add("  $limits n=${bin.count}; mean=${number(bin.meanConfidence)}; observed=${number(bin.observedFrequency)}")
            }
        }
    }

    private fun number(value: Double?): String =
        value?.let { String.format(Locale.ROOT, "%.6f", it) } ?: "INSUFFICIENT_EVIDENCE"
}
