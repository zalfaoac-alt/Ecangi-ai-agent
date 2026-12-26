package org.ecangi.agent.iaaa.governance

import android.content.Context
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.ecangi.agent.iaaa.deepmemory.Sensitivity
import org.ecangi.agent.iaaa.deepmemory.TextIndex
import org.json.JSONArray

/**
 * PRC-17: hiding numbers does not make him unknown. This says what is still in a request that can point to him: what
 * Eagle knows about him (name, home, work, family) and matters such as health or money. It is an estimate from his own
 * saved facts, shown to him as such, and never a promise that he cannot be recognised.
 */
internal object Reidentification {
    enum class Clue(vararg val slots: String) {
        NAME("name"), HOME("residence"), WORK("work", "job"), FAMILY("family"), PRIVATE_MATTER, UNKNOWN
    }

    enum class Risk { LOW, MEDIUM, HIGH }

    private const val LONG_WORD = 3

    @Volatile private var known: () -> List<FactStore.Fact> = { emptyList() }

    fun install(context: Context) {
        val app = context.applicationContext
        known = { DeepMemory.facts(app).run { if (healthy()) working("") else error("unreadable") } }
    }

    /** What is left in [messages]; [Clue.UNKNOWN] when his facts could not be looked at. */
    fun left(messages: JSONArray): Set<Clue> {
        val said = (0 until messages.length()).mapNotNull { messages.optJSONObject(it)?.opt("content") as? String }
        val rules = messages.optJSONObject(0)?.takeIf { it.optString("role") == "system" }?.opt("content")
        return runCatching { left(said.filterNot { it === rules }, known()) }.getOrDefault(setOf(Clue.UNKNOWN))
    }

    /** Pure. A fact is in the text when its own words (not its label) are. */
    fun left(texts: List<String>, facts: List<FactStore.Fact>): Set<Clue> {
        val all = " " + TextIndex.normalize(texts.joinToString(" ")) + " "
        val found = facts.filter { !it.trashed && it.slot.isNotEmpty() }.filter { fact ->
            val words = TextIndex.normalize(fact.text.substringAfter(':')).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= LONG_WORD }
            words.isNotEmpty() && words.any { word -> Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(word) + "(?![\\p{L}\\p{N}])").containsMatchIn(all) }
        }.mapNotNullTo(HashSet()) { fact -> Clue.values().firstOrNull { fact.slot.substringBefore(':') in it.slots } }
        return if (texts.any(Sensitivity::isSensitive)) found + Clue.PRIVATE_MATTER else found
    }

    /** A name points to him alone; two other things together often do. */
    fun risk(clues: Set<Clue>): Risk = when {
        Clue.NAME in clues || Clue.UNKNOWN in clues || clues.size >= 2 -> Risk.HIGH
        clues.isNotEmpty() -> Risk.MEDIUM
        else -> Risk.LOW
    }
}
