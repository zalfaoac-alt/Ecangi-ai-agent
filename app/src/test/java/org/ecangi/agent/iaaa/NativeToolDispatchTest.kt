package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NativeToolDispatchTest {
    @Test fun forbiddenToolNeverRuns() = runBlocking {
        var executed = false
        val tool = object : NativeTool {
            override val definition = ToolDefinition("test_tool", "Test", JSONObject())
            override suspend fun execute(arguments: JSONObject): String {
                executed = true
                return "{}"
            }
        }
        val dispatch = NativeToolDispatch({ null }, { mapOf("test_tool" to tool) },
            { ToolPermission.FORBIDDEN }, DenyAllAuthorizations(), null)
        val result = dispatch.executeOne(NativeToolCall("id", "test_tool", "{}"), RunPolicy("test"))
        assertFalse(result.success)
        assertFalse(executed)
    }
}
