package org.ecangi.agent.iaaa.phone

import android.content.Context
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleRisk

/** Phone actions that open the right app filled in (alarm, timer, calendar, message, call, directions). */
class PhoneModule(context: Context) : AgentModule {
    companion object { const val ID = "phone"; val ASK_FIRST = setOf("compose_message", "dial") }
    override val id = ID
    override val name = "أدوات الهاتف / Phone actions"
    override val description = "Alarm, timer, calendar event, WhatsApp/SMS/e-mail draft, call, directions. " +
        "Eagle opens the app with everything filled in; you press save, send or call."
    override val risk = ModuleRisk.LOW
    override val androidPermissions = emptyList<String>()
    override val tools: List<NativeTool> = PhoneActionTools(context.applicationContext).all
    /** The owner's decision (2026-12-04): a message or a call is shown to him in Eagle first, then the app opens. */
    override val toolPermissions = tools.associate { it.definition.name to
        if (it.definition.name in ASK_FIRST) ToolPermission.APPROVAL_REQUIRED else ToolPermission.READ_ONLY }
    override fun start() = Unit
    override fun stop() = Unit
}
