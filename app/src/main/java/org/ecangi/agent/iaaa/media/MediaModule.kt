package org.ecangi.agent.iaaa.media

import android.content.Context
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleRisk

/** Videos: YouTube links summarised by Gemini. Read only, on by default. */
class MediaModule(context: Context) : AgentModule {
    companion object { const val ID = "media" }
    override val id = ID
    override val name = "الفيديو / Videos"
    override val description = "Summarise a YouTube video or answer a question about it from its link (Gemini key needed)."
    override val risk = ModuleRisk.LOW
    override val androidPermissions = emptyList<String>()
    override val tools: List<NativeTool> = listOf(YoutubeTool(context.applicationContext))
    override val toolPermissions = tools.associate { it.definition.name to ToolPermission.READ_ONLY }
    override fun start() = Unit
    override fun stop() = Unit
}
