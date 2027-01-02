package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExecutionToolsTest {
    private fun tool(n: String) = object : NativeTool {
        override val definition = ToolDefinition(n, "d", JSONObject())
        override suspend fun execute(arguments: JSONObject) = "ok"
    }

    @Test fun aStepGetsExactlyTheToolItNamesOrNothing() {
        val tools = listOf(tool("web_search"), tool("save_to_file"))
        assertEquals("save_to_file", ExecutionTools.pick(tools, "save_to_file")!!.definition.name)
        // a disabled module's tool is not there
        assertNull(ExecutionTools.pick(tools, "screen_tap"))
    }
}
