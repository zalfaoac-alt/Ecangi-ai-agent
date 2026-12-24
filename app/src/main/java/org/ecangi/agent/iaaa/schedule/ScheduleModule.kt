package org.ecangi.agent.iaaa.schedule

import android.content.Context
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleRisk

/** Reminders and daily tasks (a morning brief, a daily job search) with phone notifications. */
class ScheduleModule(context: Context) : AgentModule {
    companion object {
        const val ID = "schedule"
        /** The notice of a daily task that his Stop held back. */
        internal const val SKIPPED_STOPPED = "لم تُنفَّذ المهمة اليوم لأن Eagle موقوف (Stop). ليعود: اكتب له " +
            "«فعّل الخدمة» أو اضغط مطولاً على ▶.\nNot run today: Eagle is stopped. To resume, write «فعّل الخدمة» " +
            "to Eagle or long-press ▶."
    }
    override val id = ID
    override val name = "التذكيرات والمهام اليومية / Reminders & daily tasks"
    override val description = "Reminders at a time you choose, and daily tasks (morning brief, job alerts) sent as notifications."
    override val risk = ModuleRisk.LOW
    override val androidPermissions = emptyList<String>()
    override val tools: List<NativeTool> = ScheduleTools(context.applicationContext).all
    init { ScheduledWorker.planAll(context.applicationContext) }  // Eagle opened: nothing planned is ever left behind
    override val toolPermissions = tools.associate { it.definition.name to ToolPermission.READ_ONLY }
    override fun start() = Unit
    /** The registry has already refused new runs; a daily task running now ends too. One-time reminders still ring. */
    override fun stop() = DailyRuns.endAll()
}
