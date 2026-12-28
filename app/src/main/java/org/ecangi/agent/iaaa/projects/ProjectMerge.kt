package org.ecangi.agent.iaaa.projects

import org.ecangi.agent.iaaa.projects.ProjectStore.ActionState
import org.ecangi.agent.iaaa.projects.ProjectStore.Entry
import org.ecangi.agent.iaaa.projects.ProjectStore.Project
import org.ecangi.agent.iaaa.projects.ProjectStore.Status

/**
 * One project known on two phones (or here and in a backup) joined into one. Each thing he decided is judged by when he
 * decided that thing, not by when anything in the project last changed: new words about the project never reopen it,
 * nor
 * bring back an action he cancelled. Nothing is dropped: entries and history of both sides stay. Pure; the order of the
 * two sides does not change what is decided, and joining the same side again changes nothing.
 */
internal object ProjectMerge {
    private fun stateSelection(a: Project, b: Project): Pair<List<String>, Long> {
        val saidA = said(a)
        val saidB = said(b)
        val selected = when {
            saidA > saidB -> ProjectStore.stateAlternatives(a)
            saidB > saidA -> ProjectStore.stateAlternatives(b)
            else -> (ProjectStore.stateAlternatives(a) + ProjectStore.stateAlternatives(b)).distinct().sorted()
        }
        val stateAt = when {
            saidA > saidB -> a.stateAt
            saidB > saidA -> b.stateAt
            selected.size > 1 -> maxOf(a.stateAt, b.stateAt, saidA)
            else -> maxOf(a.stateAt, b.stateAt)
        }
        return selected to stateAt
    }

    fun of(a: Project, b: Project): Project {
        // For equal general timestamps choose a stable base for non-state fields; no operand ordering decides state.
        val baseOrder = compareBy<Project>({ it.updated }, { it.name }, { it.objective })
        val (newer, older) = if (baseOrder.compare(a, b) >= 0) a to b else b to a
        val (selected, stateAt) = stateSelection(a, b)
        val previous = listOf(a, b).flatMap { p ->
            val date = p.stateAt.takeIf { it > 0 } ?: p.updated
            ProjectStore.stateAlternatives(p).filter { it !in selected || selected.size > 1 }.map { date to it }
        }
        return newer.copy(
            state = selected.singleOrNull().orEmpty(), stateAt = stateAt,
            stage = when {
                a.stageAt > b.stageAt -> a.stage
                b.stageAt > a.stageAt -> b.stage
                else -> maxOf(a.stage, b.stage)
            }, stageAt = maxOf(a.stageAt, b.stageAt),
            status = status(a, b), statusAt = maxOf(a.statusAt, b.statusAt),
            entries = (newer.entries.map { e -> older.entries.firstOrNull { it.id == e.id }?.let { entry(e, it) } ?: e } +
                older.entries.filter { e -> newer.entries.none { it.id == e.id } }).sortedWith(compareBy<Entry> { it.at }.thenBy { it.id }),
            history = (a.history + b.history + previous).distinct().sortedWith(compareBy<Pair<Long, String>> { it.first }.thenBy { it.second }),
            updated = maxOf(a.updated, b.updated)
        )
    }

    /** When its words were said; a stored equal-time conflict has the same decision time as its alternatives. */
    private fun said(p: Project): Long =
        if (ProjectStore.stateAlternatives(p).isEmpty()) -1 else p.stateAt.takeIf { it > 0 } ?: p.updated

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
        val content = maxOf(e, o, compareBy<Entry>({ it.at }, { it.kind }, { it.text }, { it.due }))
        return content.copy(state = from.state, stateAt = from.stateAt)
    }

    fun rank(state: ActionState): Int = when (state) {
        ActionState.PLANNED -> 0
        ActionState.EXECUTED -> 1
        ActionState.VERIFIED, ActionState.CANCELLED -> 2
    }
}
