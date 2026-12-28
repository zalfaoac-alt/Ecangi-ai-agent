package org.ecangi.agent.iaaa.schedule

import android.content.Context
import org.ecangi.agent.iaaa.execution.ExecutionStore
import org.ecangi.agent.iaaa.execution.ExecutionTasks
import org.ecangi.agent.iaaa.execution.TaskMachine
import org.ecangi.agent.iaaa.notice.Notices
import org.ecangi.agent.iaaa.projects.ProjectStore
import org.ecangi.agent.iaaa.projects.ProjectTools
import org.ecangi.agent.iaaa.promises.CommitmentStage
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.PromiseStatus
import org.ecangi.agent.iaaa.promises.PromiseStore

/** NTF-09: a reminder of something already done does not ring, and leaves the screen if it is there. */
internal object ReminderLinks {
    const val PROMISE = "promise:"
    const val TASK = "task:"
    const val ACTION = "action:"

    /** What he has, read once for a look at several reminders. */
    class Things(
        val promises: List<PromiseRecord> = emptyList(), val tasks: List<ExecutionStore.Task> = emptyList(),
        val projects: List<ProjectStore.Project> = emptyList()
    )

    /** A store that cannot be read says nothing: then the reminder rings, which is the safe side. */
    private fun things(context: Context) = Things(
        runCatching { PromiseStore(context.filesDir).load() }.getOrDefault(emptyList()),
        runCatching { ExecutionTasks.store(context).all() }.getOrDefault(emptyList()),
        runCatching { ProjectTools.store(context).all() }.getOrDefault(emptyList()))

    /** Pure: what an entry is about, also for a promise's own reminder, which the promise itself remembers. */
    fun about(e: ScheduleStore.Entry, promises: List<PromiseRecord>): String = e.about.ifEmpty {
        promises.firstOrNull { e.id in it.reminderHistory.values }?.let { PROMISE + it.id }.orEmpty()
    }

    fun about(context: Context, e: ScheduleStore.Entry): String = about(e, things(context).promises)

    /** Pure: is there such a task or project action to tie a reminder to? */
    fun known(about: String, have: Things): Boolean {
        val id = about.substringAfter(':')
        return when {
            about.startsWith(TASK) -> have.tasks.any { it.id == id }
            about.startsWith(ACTION) -> have.projects.any { p -> p.entries.any { it.id == id && it.kind == "action" } }
            about.startsWith(PROMISE) -> have.promises.any { it.id == id }
            else -> false
        }
    }

    fun known(context: Context, about: String): Boolean = known(about, things(context))

    /** Pure: is what it is about done or given up? Anything unknown is not. */
    fun finished(e: ScheduleStore.Entry, have: Things): Boolean {
        val about = about(e, have.promises)
        val id = about.substringAfter(':')
        return when {
            about.startsWith(PROMISE) -> have.promises.firstOrNull { it.id == id }?.let { kept(it, e.created) } == true
            about.startsWith(TASK) -> have.tasks.firstOrNull { it.id == id }?.let { task ->
                task.state == TaskMachine.State.CANCELLED || task.state == TaskMachine.State.COMPLETED &&
                    (task.resultConfirmed || org.ecangi.agent.iaaa.execution.StepVerifier.allVerified(task))
            } == true
            about.startsWith(ACTION) -> have.projects.any { p ->
                p.entries.any {
                    it.id == id &&
                        (it.state != ProjectStore.ActionState.PLANNED || p.status == ProjectStore.Status.CLOSED)
                }
            }
            else -> false
        }
    }

    /** A repeating promise opens again after each round: the reminder of the round that was kept is over too. */
    private fun kept(promise: PromiseRecord, set: Long): Boolean = promise.status != PromiseStatus.OPEN ||
        set > 0 && promise.track?.history.orEmpty().any { it.stage == CommitmentStage.FULFILLED && it.at > set }

    fun finished(context: Context, e: ScheduleStore.Entry): Boolean = finished(e, things(context))

    /** Switched off, not deleted; its alarm and its notice go. */
    fun end(context: Context, store: ScheduleStore, e: ScheduleStore.Entry) {
        if (e.enabled || e.offer.isNotEmpty())
            store.update(e.id) { it.copy(enabled = false, offer = "", lastStatus = ReminderDelivery.SUBJECT_DONE) }
            ?.let { ScheduledWorker.plan(context, it) }
        Notices.withdraw(context, ReminderActions.key(e.id), ReminderActions.noticeId(e.id))
    }

    /** Ends every reminder, waiting or already rung, whose subject is done. */
    fun sweep(context: Context) = runCatching {
        val store = ScheduledWorker.store(context)
        val live = store.all().filter(Occasions::live)
        if (live.isEmpty()) return@runCatching
        val have = things(context)
        live.filter { finished(it, have) }.forEach { end(context, store, it) }
    }
}
