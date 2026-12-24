package org.ecangi.agent.iaaa.personal

import android.Manifest
import android.content.Context
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleRisk

/** The owner's calendar, contacts and notifications, read only; turned on by him (Android asks for each permission). */
class PersonalModule(context: Context) : AgentModule {
    companion object { const val ID = "personal" }
    override val id = ID
    override val name = "بياناتي / My calendar, contacts, notifications"
    override val description = "Eagle reads your calendar, finds contact numbers and summarises recent notifications " +
        "(one-time codes and banking apps are never read). Nothing is changed or sent."
    override val risk = ModuleRisk.MEDIUM
    override val androidPermissions = listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.READ_CONTACTS)
    override val tools: List<NativeTool> = PersonalTools(context.applicationContext).all
    override val toolPermissions = tools.associate { it.definition.name to ToolPermission.READ_ONLY }
    /** Being switched on after it was off: what arrived before Eagle knew it was off is not shown either. */
    override fun start() { if (EagleNotificationListener.switchedOffNow()) EagleNotificationListener.clear() }
    /** Switched off: what was already collected is forgotten at once. */
    override fun stop() = EagleNotificationListener.clear()
}
