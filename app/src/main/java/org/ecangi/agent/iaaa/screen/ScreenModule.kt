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

        /**
         * Turning Eagle on in Android Accessibility (behind Android's own warning) is the owner's consent for screen
         * control, so the module follows it while he has not decided himself. Android also connects the service again
         * on its own (restart, update): that is no new decision, and what he switched off stays off.
         */
        fun serviceConnected(registry: org.ecangi.agent.iaaa.modules.ModuleRegistry) = registry.enableByDefault(ID)
    }
    override val id = ID
    override val name = "التحكم بالشاشة / Screen control"
    override val description = "Eagle reads the screen and taps, types and scrolls in other apps. " +
        "Needs Eagle enabled in Android Settings > Accessibility. Stop button always visible."
    override val risk = ModuleRisk.HIGH
    override val androidPermissions = emptyList<String>()
    override val tools: List<NativeTool> = screenTools.all
    override val toolPermissions = tools.associate { it.definition.name to ToolPermission.READ_ONLY }
    override fun start() { ScreenPolicy.moduleOff.set(false); ScreenPolicy.resume() }
    /**
     * Switching the module off refuses further screen actions, but is not the owner's Stop: it broadcasts nothing,
     * so no other module is cancelled and Radar approval and the overnight queue stay as they are.
     */
    override fun stop() {
        ScreenPermit.switchOff()
        EagleAccessibilityService.instance?.endScreenWork()   // waits for a dispatch in progress, then none can follow
    }
}
