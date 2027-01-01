package org.ecangi.agent.iaaa.learning

import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleRisk

/**
 * The owner's switch for learning from experience. It exports no tool: nothing here can be called by the model. Off
 * means no more counting; the rules he approved stay until he drops them.
 */
class LearningModule : AgentModule {
    override val id = ID
    override val name = "التعلم المتقدم / Advanced Learning"
    override val description = "Counts what worked, failed or was declined, on this phone only, and suggests rules. " +
        "A rule applies only after you approve it, and never changes permissions."
    override val risk = ModuleRisk.LOW
    override val androidPermissions = emptyList<String>()
    override val tools = emptyList<NativeTool>()
    override val toolPermissions = emptyMap<String, ToolPermission>()
    override fun start() = Unit
    /** Switched off: no save can begin to take effect. Reported as not complete while one is still taking effect. */
    override fun stop() = check(LearningPermit.settle()) { "one learning save is still ending" }

    companion object { const val ID = "learning" }
}
