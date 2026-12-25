package org.ecangi.agent.iaaa.schedule

import android.content.Context
import org.ecangi.agent.iaaa.modules.ModulePermit
import org.ecangi.agent.iaaa.modules.ModuleRegistry

/**
 * The owner's switch and his Stop over daily tasks. They ask a model, so they need the module on. A one-time reminder
 * is a note he already wrote: it costs nothing and still rings while the module is off.
 */
internal object DailyWork {
    const val SKIPPED_OFF = "skipped_module_off"
    const val SKIPPED_STOPPED = "skipped_stopped"
    const val STOP_NOTICE = "لم تُنفَّذ المهمة اليوم لأن Eagle موقوف (Stop). " +
        "ليعود: اكتب له «فعّل الخدمة» أو اضغط مطولاً على ▶.\n" +
        "Not run today: Eagle is stopped. To resume, write «فعّل الخدمة» to Eagle or long-press ▶."

    /** Null while the module is off or its state cannot be read: then nothing runs. */
    fun permit(context: Context): ModulePermit? =
        runCatching { ModulePermit.take(ModuleRegistry.forApp(context), ScheduleModule.ID) }.getOrNull()

    /** Why this run does not happen, or null when it may. */
    fun refusal(permit: ModulePermit?, stopped: Boolean): String? = when {
        permit == null -> SKIPPED_OFF
        stopped -> SKIPPED_STOPPED
        else -> null
    }

    fun skipped(store: ScheduleStore, id: String, stamp: String, why: String): ScheduleStore.Entry? =
        store.update(id) { it.copy(lastRun = stamp, lastStatus = why, retryAt = "") }
}
