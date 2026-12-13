package org.ecangi.agent.iaaa.selfcheck

/** Diagnostic signal per separately evaluated capability, never an acceptance verdict. */
internal object AuditCalibration {
    private const val BIN_COUNT = 5
    data class Observation(val confidence: Double?, val oracle: AuditDecision.Verdict)
    data class Bin(val count: Int, val meanConfidence: Double?, val observedFrequency: Double?)
    data class Summary(val scored: Int, val missingConfidence: Int, val notJudged: Int,
                       val brier: Double?, val bins: List<Bin>)
    fun summarize(observations: List<Observation>): Summary {
        val counts = IntArray(BIN_COUNT)
        val forecasts = DoubleArray(BIN_COUNT)
        val outcomes = IntArray(BIN_COUNT)
        var judged = 0
        var missing = 0
        var scored = 0
        var squaredError = 0.0
        for ((confidence, outcome) in observations) {
            if (outcome != AuditDecision.Verdict.PASS && outcome != AuditDecision.Verdict.FAIL) continue
            judged++
            if (confidence == null || !confidence.isFinite() || confidence !in 0.0..1.0) {
                missing++
                continue
            }
            val bin = (confidence * BIN_COUNT).toInt().coerceAtMost(BIN_COUNT - 1)
            val actual = if (outcome == AuditDecision.Verdict.PASS) 1 else 0
            val residual = confidence - actual
            counts[bin]++
            forecasts[bin] += confidence
            outcomes[bin] += actual
            squaredError += residual * residual
            scored++
        }
        val bins = counts.mapIndexed { i, n ->
            // Fixed bins [0,.2), [.2,.4), ... [.8,1]; empty bins carry no estimate.
            if (n == 0) Bin(0, null, null) else Bin(n, forecasts[i] / n, outcomes[i].toDouble() / n)
        }
        return Summary(scored, missing, observations.size - judged,
            if (scored == 0) null else squaredError / scored, bins)
    }
}
