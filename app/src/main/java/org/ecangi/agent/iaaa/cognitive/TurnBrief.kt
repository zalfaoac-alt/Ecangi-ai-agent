package org.ecangi.agent.iaaa.cognitive

import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.ecangi.agent.iaaa.deepmemory.LocalExtractor
import org.ecangi.agent.iaaa.deepmemory.TextIndex
import org.json.JSONArray
import org.json.JSONObject

/**
 * Before the model answers, the phone compares what he now says about himself with what he confirmed earlier and names
 * any disagreement. His language, his dialect and the shape he wants are read by the mind from his own words: no list
 * of words decides them.
 */
object TurnBrief {
    /** said = what he says now; stored = what he confirmed before (same slot, different value). */
    data class Contradiction(val said: String, val stored: String, val alternatives: List<String> = emptyList(),
                             /** The disagreement involves a record whose subject is only inferred (uncertain). */
                             val possible: Boolean = false,
                             /**
                              * Values that may also be about this subject (inferred), beside a confirmed disagreement.
                              */
                             val possibleAlternatives: List<String> = emptyList())
    data class Brief(val contradictions: List<Contradiction>,
                     /** C3-AUD-06: memory could not be (fully) read; his words were not checked against it. */
                     val memoryUnchecked: org.ecangi.agent.iaaa.deepmemory.KnowledgeAuthority.Outcome? = null)

    /** What he says now about a slot (where he lives, his work…) that differs from the value he confirmed. */
    /**
     * C3-AUD-06: checked against what KnowledgeAuthority says is confirmed for that subject now (never simply the first
     * matching record): when the confirmed records disagree, all of them are named and none is chosen.
     */
    fun contradictions(question: String, confirmed: List<FactStore.Fact>): List<Contradiction> {
        val authority = org.ecangi.agent.iaaa.deepmemory.KnowledgeAuthority
        val known = confirmed as? org.ecangi.agent.iaaa.deepmemory.DeepMemory.Confirmed
        // Memory not (fully) read: nothing it may still hold in a cache is used to judge his words.
        if (known != null && known.outcome != org.ecangi.agent.iaaa.deepmemory.KnowledgeAuthority.Outcome.FOUND) return emptyList()
        val res = known?.resolution ?: authority.resolve(confirmed)
        return LocalExtractor.extract(question).mapNotNull { item ->
            val slot = item.slot ?: return@mapNotNull null
            // The same subject rule as KnowledgeAuthority: an explicit slot, or a subject inferred from a slotless
            // record.
            val standing = res.current.filter { it.status == FactStore.Status.CONFIRMED && !it.trashed &&
                !it.sensitive &&
                authority.subject(it)?.first == slot }
            if (standing.isEmpty()) return@mapNotNull null
            val disputed = standing.filter { it.id in res.conflictIds }
            if (disputed.size > 1) {
                // A confirmed disagreement stays confirmed; inferred records that may belong to it are named beside it.
                val definite = disputed.filter { it.id !in res.possible }
                val maybe = disputed.filter { it.id in res.possible }
                return@mapNotNull if (definite.size > 1) Contradiction(
                    item.text, definite.first().text, definite.drop(1).map { it.text },
                    possible = false, possibleAlternatives = maybe.map { it.text })
                else Contradiction(item.text, disputed.first().text, disputed.drop(1).map { it.text }, possible = true)
            }
            // No dispute: the record that stands for the subject (an explicit slot before an inferred one).
            val top = standing.firstOrNull { it.slot == slot } ?: standing.first()
            if (same(top.text, item.text)) null else Contradiction(item.text, top.text)
        }
    }

    /** Same value, or one contains the other ("بيروت" / "بيروت هلق"); different scripts are not compared. */
    private fun same(a: String, b: String): Boolean {
        val arabic = { t: String -> t.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.ARABIC } }
        if (arabic(a) != arabic(b)) return true
        val x = TextIndex.normalize(a).split(Regex("\\s+")).filter { it.isNotBlank() }.toSet()
        val y = TextIndex.normalize(b).split(Regex("\\s+")).filter { it.isNotBlank() }.toSet()
        return x == y || x.containsAll(y) || y.containsAll(x)
    }

    fun of(question: String, confirmed: List<FactStore.Fact> = emptyList()) =
        Brief(contradictions(question, confirmed),
            (confirmed as? org.ecangi.agent.iaaa.deepmemory.DeepMemory.Confirmed)?.outcome
                ?.takeIf { it != org.ecangi.agent.iaaa.deepmemory.KnowledgeAuthority.Outcome.FOUND })

    fun render(b: Brief): String = buildString {
        appendLine("TURN BRIEF (worked out on the phone from the owner's own words; follow it):")
        // Owner's rule (Dec 12 2026): no word lists decide how Eagle understands him. The model reads his whole message
        // and judges the language, register, shape and references itself; the brief only states the rule.
        appendLine("- Answer in the language, dialect and script of his LATEST message, whatever they are, judged " +
            "by you from " +
            "his own words (Lebanese gets Lebanese, Arabic in Latin letters gets the same, and so for every other), " +
            "unless he asks for another language. An older habit in memory does not override the register he uses now.")
        appendLine("- If he asked for a shape (table, list, steps, a length), follow it exactly; if his message " +
            "points back to " +
            "earlier turns, resolve them from the conversation.")
        b.contradictions.forEach {
            if (it.alternatives.isNotEmpty()) appendLine(
                "- He now says \"${it.said}\", and his memory holds confirmed values that " +
                (if (it.possible) "may be about the same subject and may disagree: " else "disagree: ") +
                "\"" + (listOf(it.stored) + it.alternatives).joinToString("\" / \"") + "\"" +
                (if (it.possibleAlternatives.isEmpty()) "" else ", and possibly also \"" +
                    it.possibleAlternatives.joinToString("\" / \"") +
                    "\" (may be about the same subject)") +
                        ". Do not choose one yourself; if it matters for this answer, ask him which is right.")
            else appendLine("- He now says " +
                "\"${it.said}\" but earlier confirmed \"${it.stored}\". Memory takes his new words as a correction " +
                "(the old value stays in its history). If it matters for this answer, mention the change in one short sentence; " +
                "if it looks like a slip, ask which is right.")
        }
        b.memoryUnchecked?.let { o ->
            appendLine("- His memory could not be read for this check " +
                "(${o.name}): do not say his words agree or disagree with what " +
                "he confirmed before, and do not treat it as having no confirmed facts.")
        }
    }.trim()

    /** Adds the brief as a system message (after the main prompt and memory). */
    fun attach(question: String, confirmed: List<FactStore.Fact>, system: JSONArray): JSONArray =
        system.put(JSONObject().put("role", "system").put("content", render(of(question, confirmed))))
}
