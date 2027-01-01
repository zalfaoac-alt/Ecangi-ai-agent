package org.ecangi.agent.iaaa.execution

import android.content.Context
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.ecangi.agent.iaaa.notice.Notice
import org.ecangi.agent.iaaa.notice.NoticeKind
import org.ecangi.agent.iaaa.notice.NoticeLedger
import org.ecangi.agent.iaaa.notice.NoticePlace
import org.ecangi.agent.iaaa.notice.NoticeState
import org.ecangi.agent.iaaa.notice.Notices

/** What he is told of long tasks and goals, and when it stops being true. */
internal object TaskNotices {
    const val TASK = "exec:"
    const val GOAL = "goal:"
    const val CONFIRM = "confirm:"

    /** Pure: does this state wait for his decision, or is it only news. */
    fun kind(task: ExecutionStore.Task): NoticeKind =
        if (task.state == State.PAUSED && TaskBlocker.of(task) != null) NoticeKind.NEEDS_YOU else kind(task.state)

    fun kind(state: State): NoticeKind = when (state) {
        State.COMPLETED, State.PAUSED -> NoticeKind.TASKS
        else -> NoticeKind.NEEDS_YOU
    }

    fun say(context: Context, task: ExecutionStore.Task) {
        val words = ExecutionTasks.message(task) ?: return
        Notices.post(context, Notice(kind(task), TASK + task.id, "Eagle", words, NoticePlace.TASK, task.id,
            occasion = task.updated.toString()))
    }

    /** A goal, or a result that waits for his confirmation. */
    fun say(context: Context, key: String, words: String) {
        Notices.post(context, Notice(NoticeKind.NEEDS_YOU, key, "Eagle", words, NoticePlace.TASK,
            key.substringAfter(':')))
    }

    /** Pure: the notices whose task or goal has moved on since they were said (NTF-12). */
    fun old(
        rows: List<NoticeLedger.Row>, tasks: List<ExecutionStore.Task>, goals: List<GoalStore.Goal>
    ): List<NoticeLedger.Row> = rows.filter { row ->
        val about = row.key.substringAfter(':')
        val holds = when {
            row.key.startsWith(TASK) -> tasks.any { it.id == about && it.updated <= row.at }
            row.key.startsWith(CONFIRM) -> tasks.any { it.id == about && !it.resultConfirmed }
            row.key.startsWith(GOAL) -> goals.any {
                it.id == about && (it.status == GoalStore.Status.REVIEW || it.status == GoalStore.Status.OVERDUE)
            }
            else -> true
        }
        row.state == NoticeState.POSTED && !holds
    }

    fun sweep(context: Context) = runCatching {
        val rows = NoticeLedger.of(context).all()
            .filter { it.place == NoticePlace.TASK && it.state == NoticeState.POSTED }
        if (rows.isNotEmpty()) old(rows, ExecutionTasks.store(context).all(), ExecutionTasks.goals(context).all())
            .forEach { row -> Notices.withdraw(context, row.key, row.id) { it.token == row.token } }
    }
}
