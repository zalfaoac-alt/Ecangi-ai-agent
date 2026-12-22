package org.ecangi.agent.iaaa.learning

import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.cognitive.Lessons
import java.time.LocalDate

/**
 * The owner's side of learning. Only this class turns a suggestion into a rule, and only his tap reaches it: it is not
 * a tool, so the model can neither call it nor approve its own suggestions. A rule is an ordinary lesson in the
 * existing memory: it shapes how Eagle works and can never change approvals, safety rules or permissions.
 */
class LearningReview(private val store: ExperienceStore, private val memory: SovereignMemory,
                     private val today: () -> LocalDate = { LocalDate.now() }) {
    /** [origin] is the approved suggestion a rule came from, so the screen can say it in his language. */
    data class Rule(val key: String, val text: String, val kind: Lessons.Kind, val origin: String? = null)
    data class View(val suggestions: List<Suggestion>, val guesses: List<Rule>, val rules: List<Rule>,
                    val progress: Progress, val requests: Int, val refused: Int)

    private suspend fun lessons() = memory.recallAll().filter { it.key.startsWith(Lessons.PREFIX) }

    suspend fun view(): View {
        val state = store.load()
        val entries = lessons().sortedByDescending { it.timestamp }
        val (guesses, rules) = entries.partition { Lessons.basis(it) == Lessons.Basis.INFERRED }
        val approved = state.rulings.filterValues { it.ruling == Ruling.APPROVED }
        val origins = approved.entries.associate { it.value.lesson to it.key }
        fun rows(of: List<SovereignMemory.Entry>) =
            of.map { Rule(it.key, Lessons.rule(it), Lessons.kind(it), origins[it.key]) }
        return View(LearningAnalyst.suggestions(state, today(), entries.mapTo(HashSet()) { it.key }),
            rows(guesses), rows(rules), LearningStats.progress(state, today()),
            state.days.values.sumOf { it.parts.values.sum() },
            state.rulings.values.count { it.ruling == Ruling.REJECTED })
    }

    /** The suggestion must still hold on the current evidence: a stale card approves nothing. */
    private suspend fun current(id: String): Suggestion? = view().suggestions.firstOrNull { it.id == id }

    suspend fun approve(id: String): Boolean {
        val s = current(id) ?: return false
        val original = LearningIds.retired(id)
        return if (original != null) retire(original) else keep(s)
    }

    private suspend fun keep(s: Suggestion): Boolean {
        val (text, kind) = lesson(s) ?: return false
        // The rule first, the ruling second: an interruption in between only shows the same card again.
        val key = Lessons.key(text)
        memory.remember(key, Lessons.value(text, kind, Lessons.Basis.STATED, APPROVAL_NOTE))
        store.rule(s.id, OwnerRuling(Ruling.APPROVED, today(), key))
        return true
    }

    private suspend fun retire(id: String): Boolean {
        val ruling = store.load().rulings[id] ?: return false
        memory.forgetKey(ruling.lesson)
        store.rule(id, OwnerRuling(Ruling.RETIRED, today()))
        return true
    }

    suspend fun reject(id: String): Boolean {
        current(id) ?: return false
        store.rule(id, OwnerRuling(Ruling.REJECTED, today()))
        return true
    }

    /** A preference Eagle guessed becomes his rule. The guess goes to the trash with its history. */
    suspend fun confirm(key: String): Boolean {
        val e = lessons().firstOrNull { it.key == key && Lessons.basis(it) == Lessons.Basis.INFERRED } ?: return false
        memory.remember(key, Lessons.value(Lessons.rule(e), Lessons.kind(e), Lessons.Basis.STATED, CONFIRM_NOTE))
        return true
    }

    /** Drops a rule or a guess, to the trash he can restore from. */
    suspend fun drop(key: String): Boolean = key.startsWith(Lessons.PREFIX) && memory.forgetKey(key) > 0

    companion object {
        internal const val APPROVAL_NOTE = "approved by his own tap on the learning screen"
        internal const val CONFIRM_NOTE = "confirmed by his own tap on the learning screen"

        /** Pure: the rule an approval creates, in English like every lesson; null for a retirement. */
        internal fun lesson(s: Suggestion): Pair<String, Lessons.Kind>? = when (s.kind) {
            SuggestionKind.DECLINED -> "He often declines ${s.subject}: do not propose it on your own; when he " +
                "asks for it himself, do it and get the details right first." to Lessons.Kind.PREFERENCE
            SuggestionKind.WEAK_ROUTE -> "${s.subject} often fails on this phone: when another tool or source can " +
                "do the same, try that first, and tell him plainly if ${s.subject} fails." to Lessons.Kind.EXPERIENCE
            SuggestionKind.WORK_TIME -> "He mostly works with you in the ${s.subject.lowercase()}: when he leaves " +
                "the time of something non-urgent open, suggest that part of the day." to Lessons.Kind.PREFERENCE
            SuggestionKind.RETIRE -> null
        }
    }
}
