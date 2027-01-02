package org.ecangi.agent.iaaa.schedule

import android.content.Context
import androidx.work.ExistingWorkPolicy
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleRisk
import org.ecangi.agent.iaaa.brief.Briefs
import org.ecangi.agent.iaaa.brief.PersonTools
import org.ecangi.agent.iaaa.brief.SelfReview
import org.ecangi.agent.iaaa.foresight.DecisionTool
import org.ecangi.agent.iaaa.foresight.ForecastTools
import org.ecangi.agent.iaaa.foresight.ForecastWorker
import org.ecangi.agent.iaaa.foresight.WhatIf
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.trial.TrialTools
import org.ecangi.agent.iaaa.watch.WatchTools
import org.ecangi.agent.iaaa.watch.WatchWorker

/**
 * What concerns his time: reminders, daily tasks with the brief among them, subjects watched, and what is to be
 * expected.
 */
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
    override val description = "Reminders at a time you choose, daily tasks (morning brief, job alerts) and subjects watched for a change, sent as notifications; forecasts that are checked on their day, help with decisions, a page for each person he deals with, and a trial of new models before any change."
    override val risk = ModuleRisk.LOW
    override val androidPermissions = emptyList<String>()
    override val tools: List<NativeTool> = ScheduleTools(app).all + WatchTools(app).all + ForecastTools(app).all +
        WhatIf.all +
        DecisionTool { ModelProviderFactory.create(app, freeFirstChat = true) } + PersonTools(app).all +
            SelfReview(app) + TrialTools(app).all
    init {   // Eagle opened: nothing planned is ever left behind
        ScheduledWorker.planAll(app)
        WatchWorker.plan(app, policy = ExistingWorkPolicy.KEEP)
        ForecastWorker.plan(app, policy = ExistingWorkPolicy.KEEP)
    }
    override val toolPermissions = tools.associate { it.definition.name to ToolPermission.READ_ONLY }
    override fun start() { Briefs.ensure(app) }
    /** A daily run that was cancelled with the module had not planned its next day. */
    override fun resumed() { ScheduledWorker.planAll(app); WatchWorker.plan(app); ForecastWorker.plan(app) }
    override fun stop() = Unit
}
