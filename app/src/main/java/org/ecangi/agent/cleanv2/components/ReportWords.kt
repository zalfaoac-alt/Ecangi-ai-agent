package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.UiWords
import org.ecangi.agent.cleanv2.tr
import java.util.Locale

/**
 * The health report itself is written in English, for whoever repairs Eagle. His screen says the same in his language:
 * each English sentence is looked up in Eagle's one dictionary, and what was measured is put back in its place.
 */
internal object ReportWords {
    /** The sentences that carry a name or a number; the more exact one stands first. */
    val templates = listOf(
        "opening, last 7 days: half within %s ms (%s starts)", "opening, last 7 days: %s",
        "slow or frozen frames, last 7 days: %s% of %s", "slow or frozen frames, last 7 days: %s",
        "late touches, last 7 days: %s% of %s", "late touches, last 7 days: %s",
        "screen stops of 0.7 s or more, last 7 days: %s, the longest %s ms", "screen stops of 0.7 s or more, last 7 days: %s",
        "used by Eagle, last 7 days (counted by Android): processor %s s, awake in the background %s s, %s background jobs, " +
            "received %s KB, sent %s KB",
        "database of %s: OK", "database of %s: DAMAGED%s", "database of %s: UNAVAILABLE%s",
        "%s: today %s · this month %s · monthly budget %s (reached based on recorded charges)",
        "%s: today %s · this month %s · monthly budget %s", "%s + unpriced usage",
        "%s does not work now", "The database of %s is damaged", "The database of %s could not be checked",
        "A data file is large: %s", "Eagle became slower: %s", "The app crashed: %s", "Background work failed: %s",
        "The app's process ended: %s", "Diagnostic rule %s failed", "The same failure repeated %s times today",
        "An action's approval evidence is %s")

    private val shapes = templates.associateWith { one -> Regex(one.split("%s").joinToString("(.*?)", transform = Regex::escape)) }
    private val byEnglish: Map<String, String> by lazy {
        UiWords.table.entries.reversed().associate { (arabic, other) -> other.first to arabic }
    }
    private val measured = Regex("(.+): (-?\\d+) ?(bytes|KB|ms|%|calls|tokens) \\(([A-Z]+)\\)")

    /** What is not in the dictionary stays as written, so nothing ever disappears from his screen. */
    fun of(english: String): String = exact(english) ?: amount(english) ?: filled(english) ?: english

    private fun exact(english: String): String? =
        byEnglish[english]?.let { UiWords.translate(it, Locale.getDefault().language) }

    private fun filled(english: String): String? = shapes.entries.firstNotNullOfOrNull { (template, shape) ->
        val values = shape.matchEntire(english)?.groupValues?.drop(1) ?: return@firstNotNullOfOrNull null
        exact(template)?.let { words -> UiWords.fill(words, values.map(::of)) }
    }

    /** One measured amount, in units that say something to a person. */
    private fun amount(english: String): String? {
        val name = english.substringBeforeLast(": ")
        val found = measured.matchEntire(english)?.groupValues
        return when {
            english == "$name: — (UNAVAILABLE)" -> of(name) + ": " + tr("غير متوفر")
            found == null -> null
            else -> of(name) + ": " + inUnits(found[2].toLong(), found[3]) + if (found[4] == "ESTIMATED") " (" + tr("تقدير") + ")" else ""
        }
    }

    private fun inUnits(value: Long, unit: String): String = when (unit) {
        "bytes" -> tr("%s ميغابايت", tenths(value, BYTES))
        "KB" -> tr("%s ميغابايت", tenths(value, KILOBYTES))
        "ms" -> tr("%s ثانية", tenths(value, MILLIS))
        "%" -> "$value%"
        else -> "$value"
    }

    private fun tenths(value: Long, whole: Double) = String.format(Locale.ROOT, "%.1f", value / whole)

    private const val BYTES = 1024.0 * 1024
    private const val KILOBYTES = 1024.0
    private const val MILLIS = 1000.0
}
