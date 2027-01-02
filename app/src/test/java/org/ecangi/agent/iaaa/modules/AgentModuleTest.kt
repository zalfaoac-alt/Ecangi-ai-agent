package org.ecangi.agent.iaaa.modules

import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolPermission
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class AgentModuleTest {
    @Test fun standardWorkTagIsNamespacedToModule() {
        val tool = object : NativeTool {
            override val definition = ToolDefinition("test_echo", "Echo", JSONObject())
            override suspend fun execute(arguments: JSONObject) = "done"
        }
        val module = object : AgentModule {
            override val id = "local-index"
            override val name = "Index"
            override val description = "Private local index only"
            override val risk = ModuleRisk.MEDIUM
            override val androidPermissions = emptyList<String>()
            override val tools = listOf(tool)
            override val toolPermissions = mapOf("test_echo" to ToolPermission.READ_ONLY)
            override fun start() {}
            override fun stop() {}
        }
        assertEquals("ignacio-module:local-index", module.workTag)
        assertEquals(listOf(tool), module.tools)
        assertEquals(ModuleRisk.MEDIUM, module.risk)
    }
}
