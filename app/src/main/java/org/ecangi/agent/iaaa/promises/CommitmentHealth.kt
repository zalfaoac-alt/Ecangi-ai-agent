package org.ecangi.agent.iaaa.promises

import org.json.JSONArray
import org.json.JSONObject

/**
 * The engine's own check, made in every round on the phone itself. What can be put right safely is put right alone;
 * the rest is told to the owner. A repair never reopens, closes or deletes a commitment.
 */
internal data class CommitmentHealth(
    val at: Long = 0, val problems: Set<Problem> = emptySet(),
    /** Repairs made alone and texts given up, since the start. */
    val repaired: Int = 0, val skipped: Int = 0,
    /** The day he was last told, so the same trouble is said once a day. */
    val toldOn: String = ""
) {
    enum class Problem(val serious: Boolean) {
        REGISTER_UNREADABLE(true), CHOICES_UNREADABLE(true), SEARCH_FAILED(true), REMINDERS_FAILED(true),
        NOT_SHOWN(false), CLOSED_WRONGLY(false), TEXT_SKIPPED(false)
    }

    val serious: Set<Problem> get() = problems.filterTo(linkedSetOf()) { it.serious }

    companion object {
        /** Rows whose parts contradict each other. The more careful reading wins: finished stays finished. */
        fun repair(rows: List<PromiseRecord>): List<PromiseRecord> {
            val ids = rows.mapTo(hashSetOf()) { it.id }
            return rows.map { row ->
                val track = row.track ?: return@map row
                val stage = when {
                    CommitmentLifecycle.statusOf(track.stage) == row.status || row.status == PromiseStatus.OPEN ->
                        track.stage
                    row.status == PromiseStatus.DONE -> CommitmentStage.FULFILLED
                    else -> CommitmentStage.DISMISSED
                }
                val needs = track.needs.filterTo(linkedSetOf()) { it in ids && it != row.id }
                val question = track.suggestion.takeUnless { stage.closed }
                row.copy(status = CommitmentLifecycle.statusOf(stage),
                    track = track.copy(stage = stage, needs = needs, suggestion = question))
            }
        }

        /** A phone clock that was ahead for a while must not leave the search waiting for that day. */
        fun repair(state: CommitmentState, now: Long): CommitmentState =
            state.copy(chatsTo = CommitmentWindows.reached(state.chatsTo, now),
                chatsOwed = CommitmentWindows.reached(state.chatsOwed, now),
                chatsKnown = CommitmentWindows.reached(state.chatsKnown, now),
                lastSearch = minOf(state.lastSearch, now), lastAlert = minOf(state.lastAlert, now))

        fun encode(value: CommitmentHealth): JSONObject = JSONObject().put("at", value.at)
            .put("problems", JSONArray().apply { value.problems.forEach { put(it.name) } })
            .put("repaired", value.repaired).put("skipped", value.skipped).put("toldOn", value.toldOn)

        fun decode(row: JSONObject): CommitmentHealth {
            val problems = row.getJSONArray("problems")
            return CommitmentHealth(row.getLong("at"),
                List(problems.length()) { Problem.valueOf(problems.getString(it)) }.toSet(),
                row.getInt("repaired"), row.getInt("skipped"), row.getString("toldOn"))
        }
    }
}
