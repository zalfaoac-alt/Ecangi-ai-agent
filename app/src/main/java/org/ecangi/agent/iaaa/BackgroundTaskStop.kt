package org.ecangi.agent.iaaa

import android.content.Context
import org.ecangi.agent.iaaa.screen.ScreenPolicy

/**
 * The owner's Stop and background tasks. Stop ends every waiting or running task for good, in the saved list first, so
 * neither opening the app nor lifting Stop a moment later starts one again. Only his own new request starts work.
 */
internal object BackgroundTaskStop {
    /** Nothing was created: the owner had stopped Eagle. The screen says it in his language. */
    class Refused : IllegalStateException("Stopped by the owner; no background task was created")

    /** Takes no lock, for the task list: Stop holds its own lock while it writes that list. */
    fun isOn(): Boolean = ScreenPolicy.stopped.get()

    /** The moment work was asked for, or null while Eagle is stopped. */
    fun admission(): Long? = synchronized(ScreenPolicy) { ScreenPolicy.stops.takeUnless { ScreenPolicy.stopped.get() } }

    /** Runs [start] only when no Stop came since [admission]; Stop waits for it, so nothing slips in behind it. */
    fun <T : Any> ifStill(admission: Long?, start: () -> T): T? = synchronized(ScreenPolicy) {
        if (admission == null || admission != admission()) null else start()
    }

    fun cancelAll(store: BackgroundTaskStore, scheduler: BackgroundTaskController.Scheduler) {
        // The saved list first: a late step can then no longer be recorded, nor its task queued again.
        val listed = runCatching { store.cancelActive() }
        runCatching { scheduler.cancelAll() }
        listed.getOrNull()?.forEach { runCatching { scheduler.cancel(it) } }
    }

    /** Registered once at process start, before any screen or worker runs. */
    fun follow(context: Context) {
        val app = context.applicationContext
        ScreenPolicy.addStopListener { stop ->
            if (stop) cancelAll(BackgroundTaskStore(app.filesDir), BackgroundTaskController.AndroidScheduler(app))
        }
    }
}
