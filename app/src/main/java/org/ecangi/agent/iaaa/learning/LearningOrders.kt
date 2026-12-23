package org.ecangi.agent.iaaa.learning

import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.cognitive.Lessons
import java.time.ZoneId

/**
 * Audit AL-01, AL-02: approving or withdrawing a rule changes two files, the rulings and his memory. His order is
 * written first, then the rule changes, then the order is closed, so an app that dies anywhere in between finishes
 * exactly what he tapped the next time the screen is opened. [written] is where tests stop the app between two writes.
 */
internal class LearningOrders(private val store: ExperienceStore, private val memory: SovereignMemory,
                              private val written: () -> Unit) {
    suspend fun give(id: String, order: OwnerRuling) {
        store.rule(id, order)
        written()
        finish(id)
    }

    suspend fun finishInterrupted() {
        val open = setOf(Ruling.APPROVING, Ruling.RETIRING)
        store.load().rulings.filterValues { it.ruling in open }.keys.forEach { finish(it) }
    }

    /** Completes an order he gave. Running it twice, or after any interruption, ends in the same state. */
    private suspend fun finish(id: String) {
        val order = store.load().rulings[id] ?: return
        if (order.ruling == Ruling.APPROVING) {
            if (!alreadyWritten(order)) write(id, order.lesson)
            written()
            store.rule(id, order.copy(ruling = Ruling.APPROVED))
        } else if (order.ruling == Ruling.RETIRING) {
            memory.forgetKey(order.lesson)
            written()
            store.rule(id, OwnerRuling(Ruling.RETIRED, order.day))
        }
    }

    /** In force, or written by this order and dropped by him since: his later decision is not undone. */
    private suspend fun alreadyWritten(order: OwnerRuling): Boolean {
        val approved = order.day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        return memory.recall(order.lesson).isNotEmpty() ||
            memory.trashed().any { it.key == order.lesson && it.timestamp >= approved }
    }

    private suspend fun write(id: String, key: String) {
        val kind = LearningIds.kind(id) ?: return
        val approved = Suggestion(id, kind, id.substringAfter(':'), 0, 0)
        val (text, lessonKind) = LearningReview.lesson(approved) ?: return
        memory.remember(key, Lessons.value(text, lessonKind, Lessons.Basis.STATED, LearningReview.APPROVAL_NOTE))
    }
}
