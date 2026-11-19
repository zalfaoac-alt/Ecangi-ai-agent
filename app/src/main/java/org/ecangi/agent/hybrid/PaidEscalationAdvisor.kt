package org.ecangi.agent.hybrid

import java.util.Locale

/**
 * Published-price snapshot as at 2026-11-19, NOT a real-time quote.
 * Ranking only measures a transparent sample API token cost, never
 * unverified inference quality, speed or business ROI.
 */
data class PaidAlternative(
    val provider: String,
    val model: String,
    val inputUsdPerMillion: Double,
    val outputUsdPerMillion: Double,
    val officialUrl: String,
    val capability: String,
    val speed: String = "Not benchmarked",
    val quality: String = "Not independently benchmarked"
) {
    fun sampleCost(inputTokens: Int = 1000, outputTokens: Int = 500): Double =
        (inputTokens * inputUsdPerMillion + outputTokens * outputUsdPerMillion) /
            1_000_000.0
}

object PaidEscalationAdvisor {
    private val catalog = listOf(
        PaidAlternative("Gemini", "gemini-2.5-flash-lite", 0.10, 0.40,
            "https://ai.google.dev/gemini-api/docs/pricing",
            "Text and model-native tools, availability subject to account and region"),
        PaidAlternative("DeepSeek", "deepseek-flash", 0.30, 1.20,
            "https://api-docs.deepseek.com/quick_start/pricing/",
            "Reasoning/text and tool calling; PEAK uncached rates"),
        PaidAlternative("OpenAI", "gpt-4.1-mini", 0.40, 1.60,
            "https://developers.openai.com/api/docs/models/gpt-4.1-mini",
            "Text and tool calling; verify current availability and account")
    )

    fun ranked(): List<PaidAlternative> = catalog.sortedBy { it.sampleCost() }

    fun report(reason: String): String = buildString {
        append("Free options exhausted or unavailable. No paid request, upgrade, ")
            .append("purchase, invoice or subscription was performed.\n")
        append("Reason: ").append(reason.take(220)).append('\n')
        append("Options sorted by estimated token-cost efficiency only; ")
            .append("not a quality/speed ranking. Sample: 1000 uncached input + ")
            .append("500 output tokens, USD. Source snapshot 2026-11-19, not a live quote:\n")
        ranked().forEachIndexed { i, option ->
            append(i + 1).append(". ").append(option.provider).append(" / ")
                .append(option.model).append(": ~USD ")
                .append(String.format(Locale.US, "%.5f", option.sampleCost()))
                .append(" per sample. USD/1M in/out: ")
                .append(option.inputUsdPerMillion).append("/")
                .append(option.outputUsdPerMillion).append(". Capability: ")
                .append(option.capability).append(". Speed: ").append(option.speed)
                .append("; model quality: ").append(option.quality)
                .append(". Official reference: ").append(option.officialUrl).append('\n')
        }
        append("Actual cost depends on tokens, cache, taxes and extra tools. ")
            .append("Actual speed/quality comparison requires a benchmark. ")
            .append("No payment is enabled in this build. Future paid activation ")
            .append("requires explicit review of the exact provider/model, ")
            .append("maximum USD commitment and final owner approval.")
    }
}

class NoFreeCapacityException(reason: String) :
    IllegalStateException(PaidEscalationAdvisor.report(reason))
