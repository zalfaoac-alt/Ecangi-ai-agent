package org.ecangi.agent.iaaa.radar

import android.content.Context
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleRisk

internal class RadarModule(private val startRadar: () -> Unit, private val stopRadar: () -> Unit) : AgentModule {
    constructor(context: Context) : this(
        { RadarRuntime.get(context).start() }, { RadarRuntime.get(context).disableModule() })
    override val id = ID
    override val name = "رادار الفرص / Radar des opportunités"
    override val description = "Recherche de sources autorisées, suivi local et notifications facultatives."
    override val risk = ModuleRisk.LOW
    override val androidPermissions = emptyList<String>()
    // No model-callable permission, source configuration, sending, or application tool.
    override val tools = emptyList<NativeTool>()
    override val toolPermissions = emptyMap<String, ToolPermission>()
    override fun start() = startRadar()
    override fun stop() = stopRadar()

    companion object { const val ID = "radar" }
}
