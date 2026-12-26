package org.ecangi.agent.iaaa.projects

import org.ecangi.agent.iaaa.projects.ProjectStore.ActionState
import org.ecangi.agent.iaaa.projects.ProjectStore.Entry
import org.ecangi.agent.iaaa.projects.ProjectStore.Project
import org.ecangi.agent.iaaa.projects.ProjectStore.Status

/**
 * One project known on two phones (or here and in a backup) joined into one. Each thing he decided is judged by when he
 * decided that thing, not by when anything in the project last changed: new words about the project never reopen it, nor
 * bring back an action he cancelled. Nothing is dropped: entries and history of both sides stay. Pure; the order of the
 * two sides does not change what is decided, and joining the same side again changes nothing.
 */
internal object ProjectMerge {
    fun of(a: Project, b: Project): Project {
        val (newer, older) = if (b.updated > a.updated) b to a else a to b
        val words = later(newer, older, ::said)
        val other = if (words === newer) older else newer
        // The words that gave way are kept with the date they were said, where both dates are known.
        val left = other.takeIf { it.state.isNotBlank() && it.state != words.state && it.stateAt > 0 && words.stateAt > 0 }
            ?.let { it.stateAt to it.state }
        return newer.copy(
            state = words.state, stateAt = words.stateAt,
            stage = later(newer, older, Project::stageAt).stage, stageAt = maxOf(a.stageAt, b.stageAt),
            status = status(a, b), statusAt = maxOf(a.statusAt, b.statusAt),
            entries = newer.entries.map { e -> older.entries.firstOrNull { it.id == e.id }?.let { entry(e, it) } ?: e } +
                older.entries.filter { e -> newer.entries.none { it.id == e.id } },
            history = (newer.history + older.history + listOfNotNull(left)).distinct().sortedBy { it.first },
            updated = newer.updated)
    }

    /** When its words were said; for a record that does not tell, when it last changed. Nothing said never wins. */
    private fun said(p: Project): Long = if (p.state.isBlank()) -1 else p.stateAt.takeIf { it > 0 } ?: p.updated

    /** The side that decided it last; when neither says when, the one changed last. */
    private fun later(newer: Project, older: Project, at: (Project) -> Long) = if (at(older) > at(newer)) older else newer

    /** His last decision. When the date of neither is known, the one that stops work: reopening is one word from him. */
    private fun status(a: Project, b: Project): Status = when {
        a.statusAt != b.statusAt -> if (a.statusAt > b.statusAt) a.status else b.status
        else -> maxOf(a.status, b.status)
    }

    /** An action moves forward only ([ProjectStore.markAction]), here too; between done and cancelled, his later word. */
    private fun entry(e: Entry, o: Entry): Entry {
        val from = when {
            rank(e.state) != rank(o.state) -> if (rank(e.state) > rank(o.state)) e else o
            e.stateAt != o.stateAt -> if (e.stateAt > o.stateAt) e else o
            else -> if (e.state >= o.state) e else o
        }
        return e.copy(state = from.state, stateAt = from.stateAt)
    }

    fun rank(state: ActionState): Int = when (state) {
        ActionState.PLANNED -> 0
        ActionState.EXECUTED -> 1
        ActionState.VERIFIED, ActionState.CANCELLED -> 2
    }
}
