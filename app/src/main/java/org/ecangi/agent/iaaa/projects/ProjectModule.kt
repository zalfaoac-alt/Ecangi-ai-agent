package org.ecangi.agent.iaaa.projects

import android.content.Context
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleRisk

/** The owner's projects: state, decisions, pending actions — so work resumes without explaining it again. */
class ProjectModule(context: Context) : AgentModule {
    companion object { const val ID = "projects" }
    override val id = ID
    override val name = "المشاريع / Projects"
    override val description = "Remembers each project's objective, latest state, decisions and pending actions."
    override val risk = ModuleRisk.LOW
    override val androidPermissions = emptyList<String>()
    override val tools: List<NativeTool> = ProjectTools(context.applicationContext).all
    override val toolPermissions = tools.associate { it.definition.name to ToolPermission.READ_ONLY }
    override fun start() = Unit
    override fun stop() = Unit
}
