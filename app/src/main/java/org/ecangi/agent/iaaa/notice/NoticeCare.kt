package org.ecangi.agent.iaaa.notice

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.ecangi.agent.iaaa.execution.ExecutionStore
import org.ecangi.agent.iaaa.execution.TaskNotices
import org.ecangi.agent.iaaa.schedule.ReminderLinks

/** While Eagle lives: as soon as a promise, a task, a goal or a project changes, what no longer holds is taken back. */
internal object NoticeCare {
    private const val REST_MS = 700L
    private val changes = MutableStateFlow(0L)
    val revision: StateFlow<Long> = changes

    private val hidden = MutableStateFlow(emptySet<String>())

    /** These notices left the screen because he changed how much notices say: they come back in the new dress. */
    fun hidden(tokens: Set<String>) = hidden.update { it + tokens }

    /** Said by the promise, goal and project stores after a write; it carries nothing of what was written. */
    fun changed() = changes.update { it + 1 }

    fun install(context: Context, scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)) {
        val app = context.applicationContext
        scope.launch {
            combine(ExecutionStore.revision, changes) { tasks, others -> tasks to others }.collectLatest {
                delay(REST_MS)   // several writes in a row are looked at once
                TaskNotices.sweep(app)
                ReminderLinks.sweep(app)
                Notices.settle(app)
            }
        }
        scope.launch {
            hidden.collectLatest { tokens ->
                if (tokens.isEmpty()) return@collectLatest
                delay(REST_MS)   // he may still be tapping through the choices
                NoticeHolds.restore(app, tokens)
                hidden.update { it - tokens }
            }
        }
    }
}
