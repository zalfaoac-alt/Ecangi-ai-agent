package org.ecangi.agent.iaaa.schedule

import android.content.Context
import androidx.work.ExistingWorkPolicy
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleRisk
import org.ecangi.agent.iaaa.watch.WatchTools
import org.ecangi.agent.iaaa.watch.WatchWorker

/** Reminders and daily tasks (a morning brief, a daily job search) with phone notifications. */
class ScheduleModule(context: Context) : AgentModule {
    companion object {
        const val ID = "schedule"
        /** The registry cancels work with this tag when the owner switches the module off. */
        const val TAG = "ignacio-module:$ID"
    }
    private val app = context.applicationContext
    override val workTag = TAG
    override val id = ID
    override val name = "التذكيرات والمهام اليومية / Reminders & daily tasks"
    override val description = "Reminders at a time you choose, daily tasks (morning brief, job alerts) and subjects watched for a change, sent as notifications."
    override val risk = ModuleRisk.LOW
    override val androidPermissions = emptyList<String>()
    override val tools: List<NativeTool> = ScheduleTools(context.applicationContext).all + WatchTools(app).all
    init {   // Eagle opened: nothing planned is ever left behind
        ScheduledWorker.planAll(app)
        WatchWorker.plan(app, policy = ExistingWorkPolicy.KEEP)
    }
    override val toolPermissions = tools.associate { it.definition.name to ToolPermission.READ_ONLY }
    override fun start() = Unit
    /** A daily run that was cancelled with the module had not planned its next day. */
    override fun resumed() { ScheduledWorker.planAll(app); WatchWorker.plan(app) }
    override fun stop() = Unit
}
