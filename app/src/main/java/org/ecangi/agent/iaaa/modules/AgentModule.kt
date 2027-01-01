package org.ecangi.agent.iaaa.modules

import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolPermission

enum class ModuleRisk { LOW, MEDIUM, HIGH }

/** Module lifecycle and explicit tool privileges; never infer authorization from risk. */
interface AgentModule {
    val id: String
    val name: String
    val description: String
    val risk: ModuleRisk
    val androidPermissions: List<String>
    val available: Boolean get() = true
    val tools: List<NativeTool>
    val toolPermissions: Map<String, ToolPermission>
    val workTag: String get() = "ignacio-module:$id"
    fun start()
    /** The owner has just switched the module on: work that waited while it was off may be planned again. */
    fun resumed() = Unit
    /** Must unregister listeners and cancel owned in-process work. */
    fun stop()
}
