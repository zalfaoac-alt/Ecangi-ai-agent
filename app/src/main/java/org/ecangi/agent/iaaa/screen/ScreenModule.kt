package org.ecangi.agent.iaaa.screen

import android.content.Context
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleRisk

/**
 * Full control of other apps (owner's decision, 26 Nov 2026): turned on by the owner in Settings > Modules
 * (high risk, confirmed) and in Android Accessibility. Tools run without a dialog per tap; the floating
 * Stop button and the chat Stop end it at once; banking/password apps and irreversible buttons stay excluded.
 */
class ScreenModule(context: Context) : AgentModule {
    private val screenTools = ScreenTools(context.applicationContext)
    companion object {
        const val ID = "screen"
        internal fun permissionFor(tool: String): ToolPermission = when (tool) {
            "screen_read" -> ToolPermission.READ_ONLY
            in ScreenTools.NAMES -> ToolPermission.ACTION_GATE_REQUIRED
            else -> ToolPermission.FORBIDDEN
        }
    }
    override val id = ID
    override val name = "التحكم بالشاشة / Screen control"
    override val description = "Eagle reads the screen and taps, types and scrolls in other apps. " +
        "Needs Eagle enabled in Android Settings > Accessibility. Stop button always visible."
    override val risk = ModuleRisk.HIGH
    override val androidPermissions = emptyList<String>()
    override val tools: List<NativeTool> = screenTools.all
    override val toolPermissions = tools.associate { it.definition.name to permissionFor(it.definition.name) }
    override fun start() { ScreenPolicy.resume() }
    /** Switching the module off ends the running work, but is not the owner's Stop: other modules keep working. */
    override fun stop() { ScreenPolicy.stopAll(); ScreenPolicy.resume() }
}
