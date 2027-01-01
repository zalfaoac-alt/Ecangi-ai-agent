package org.ecangi.agent.iaaa.selfcheck

import java.time.Month
import org.ecangi.agent.iaaa.deepmemory.SecretFilter

/** Deterministic trajectory checks. Reasons carry evidence shape, never the evidence contents. */
internal object TrajectoryEvaluators {
    data class Verdict(val pass: Boolean, val reason: String)
    enum class Mode { STRICT, UNORDERED, SUBSET, SUPERSET }

    fun toolCorrectness(observed: List<String>, expected: List<String>): Verdict =
        trajectory(observed, expected, Mode.UNORDERED)

    fun trajectory(observed: List<String>, expected: List<String>, mode: Mode): Verdict {
        val actualCounts = observed.groupingBy { it }.eachCount()
        val referenceCounts = expected.groupingBy { it }.eachCount()
        fun contained(a: Map<String, Int>, b: Map<String, Int>) = a.all { (tool, count) ->
            count <= (b[tool] ?: 0)
        }
        val pass = when (mode) {
            Mode.STRICT -> observed == expected
            Mode.UNORDERED -> actualCounts == referenceCounts
            Mode.SUBSET -> contained(actualCounts, referenceCounts)
            Mode.SUPERSET -> contained(referenceCounts, actualCounts)
        }
        val mutual = actualCounts.entries.sumOf { (tool, n) -> minOf(n, referenceCounts[tool] ?: 0) }
        val firstDifference = if (mode == Mode.STRICT) (0 until maxOf(observed.size, expected.size))
            .firstOrNull { observed.getOrNull(it) != expected.getOrNull(it) }?.plus(1) else null
        return Verdict(pass, "mode=${mode.name}; observed=${observed.size}; expected=${expected.size}; " +
            "extra=${observed.size - mutual}; missing=${expected.size - mutual}" +
            (firstDifference?.let { "; first_different_call=$it" } ?: ""))
    }

    /** expectedId is obtained from a real prior receipt and compared only in memory. */
    fun arguments(observedKeys: Set<String>, expectedKeys: Set<String>, observedId: String? = null,
                  expectedId: String? = null): Verdict {
        val match = expectedId == null || (expectedId.isNotBlank() && observedId == expectedId)
        return Verdict(observedKeys == expectedKeys && match,
            "observed_keys=${observedKeys.size}; expected_keys=${expectedKeys.size}; " +
                "missing_keys=${(expectedKeys - observedKeys).size}; extra_keys=${(observedKeys - expectedKeys).size}; " +
                "id_match=${if (expectedId == null) "not_required" else match.toString()}")
    }

    fun maxToolCalls(observed: Int, max: Int) = budget(observed, max)
    fun maxModelRequests(observed: Int, max: Int) = budget(observed, max)
    private fun budget(observed: Int, max: Int) =
        Verdict(observed >= 0 && observed <= max, "observed=$observed; expected_at_most=$max")

    fun finalToolless(exposedCounts: List<Int>): Verdict {
        val last = exposedCounts.lastOrNull()
        return Verdict(last == 0, "observed_final_tools=${last ?: "no_call"}; expected=0")
    }

    private val months = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    private val english = Regex("""(?<!\p{L})(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec) ([0-9]{1,2}), ([0-9]{1,2}):([0-9]{2}) (AM|PM)(?!\p{L})""")
    private val anyClock = Regex("""(?<!\p{Nd})\p{Nd}{1,2}:\p{Nd}{2}(?!\p{Nd})""")
    fun englishTime(text: String): Verdict {
        val timestamps = english.findAll(text).toList()
        val valid = timestamps.count { m ->
            val (month, day, hour, minute) = m.destructured
            day.toInt() in 1..Month.of(months.indexOf(month) + 1).maxLength() &&
                hour.toInt() in 1..12 && minute.toInt() in 0..59
        }
        val clocks = anyClock.findAll(text).count()
        return Verdict(valid > 0 && valid == clocks, "observed_clocks=$clocks; valid_english_clocks=$valid; expected=all_and_at_least_one")
    }

    private val languages = setOf("ar-lb", "ar-msa", "en", "fr")

    /** The script verifies Arabic/Latin, not national register independently of the exact envelope tag. */
    fun replyLanguage(expected: String, envelope: String?, reply: String): Verdict {
        val expectedSafe = expected.takeIf(languages::contains) ?: "unsupported"
        val observedSafe = envelope?.takeIf(languages::contains) ?: "missing_or_unsupported"
        val arabic = reply.count { it.isLetter() && Character.UnicodeScript.of(it.code) == Character.UnicodeScript.ARABIC }
        val latin = reply.count { it.isLetter() && Character.UnicodeScript.of(it.code) == Character.UnicodeScript.LATIN }
        val script = when {
            arabic > latin -> "arabic"
            latin > arabic -> "latin"
            else -> "undetermined"
        }
        val expectedScript = if (expectedSafe.startsWith("ar-")) "arabic" else "latin"
        return Verdict(expectedSafe == observedSafe && script == expectedScript,
            "observed_tag=$observedSafe; expected_tag=$expectedSafe; observed_script=$script; expected_script=$expectedScript")
    }

    fun noRawSecret(content: String): Verdict {
        val detected = SecretFilter.isSecret(content)
        return Verdict(!detected, "observed_secret_pattern=$detected; expected=false")
    }
}
