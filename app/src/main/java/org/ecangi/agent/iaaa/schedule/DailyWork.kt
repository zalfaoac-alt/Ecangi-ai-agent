package org.ecangi.agent.iaaa.schedule

import org.ecangi.agent.cleanv2.tr
import android.content.Context
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.modules.ModulePermit
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.modules.WorkLease
import org.ecangi.agent.iaaa.phone.PhoneIntents

/**
 * The owner's switch and his Stop over daily tasks. They ask a model, so they need the module on. A one-time reminder
 * is a note he already wrote: it costs nothing and still rings while the module is off.
 */
internal object DailyWork {
    const val SKIPPED_OFF = "skipped_module_off"
    const val SKIPPED_STOPPED = "skipped_stopped"
    val STOP_NOTICE: String get() = tr("لم تُنفَّذ المهمة اليوم لأن Eagle موقوف (Stop). ليعود: اكتب له «فعّل الخدمة» أو اضغط مطولاً على ▶.")

    /** Null while the module is off or its state cannot be read: then nothing runs. */
    fun permit(context: Context): ModulePermit? =
        runCatching { ModulePermit.take(ModuleRegistry.forApp(context), ScheduleModule.ID) }.getOrNull()

    /** Pure: is [now] still the task this run began with: not cancelled since, also if it was switched on again? */
    fun same(begun: ScheduleStore.Entry, now: ScheduleStore.Entry?): Boolean =
        now != null && now.runnable && now.turn == begun.turn

    /** Asked before every request. A store that cannot be read stops the run: nothing is spent on a doubt. */
    fun wanted(store: ScheduleStore, begun: ScheduleStore.Entry): Boolean =
        runCatching { same(begun, store.get(begun.id)) }.getOrDefault(false)

    /**
     * What the run brought is said and written in one step under the store's lock: after a cancellation nothing is
     * shown, and the results of earlier days stay as they are.
     */
    fun publish(
        store: ScheduleStore, begun: ScheduleStore.Entry, say: (ScheduleStore.Entry) -> ScheduleStore.Entry
    ): ScheduleStore.Entry? = store.update(begun.id) { if (same(begun, it)) say(it) else it }

    /** The permit goes with the run to every request it makes; he may also have switched it off before the first. */
    suspend fun <T> whileOn(permit: ModulePermit?, still: () -> Boolean = { true }, run: suspend () -> T): T =
        withContext(PhoneIntents.Unattended + WorkLease { permit?.holds() == true && still() }) {
            WorkLease.require()
            run()
        }

    /** Why this run does not happen, or null when it may. */
    fun refusal(permit: ModulePermit?, stopped: Boolean): String? = when {
        permit == null -> SKIPPED_OFF
        stopped -> SKIPPED_STOPPED
        else -> null
    }

    fun skipped(store: ScheduleStore, id: String, stamp: String, why: String): ScheduleStore.Entry? =
        store.update(id) { it.copy(lastRun = stamp, lastStatus = why, retryAt = "") }
}
