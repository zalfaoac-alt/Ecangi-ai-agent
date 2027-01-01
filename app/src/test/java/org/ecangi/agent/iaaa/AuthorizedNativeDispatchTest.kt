package org.ecangi.agent.iaaa

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.modules.WorkLease
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthorizedNativeDispatchTest {
    private var executions = 0
    private var starts = 0
    private val tool = object : NativeTool {
        override val definition = ToolDefinition("get_time", "Synthetic local fixture", JSONObject())
        override suspend fun execute(arguments: JSONObject): String {
            executions++
            return """{"status":"ok","datetime":"fixture"}"""
        }
    }
    private var permission = ToolPermission.READ_ONLY
    private val executor = AuthorizedNativeDispatch({ mapOf(tool.definition.name to tool) },
        { permission }, DenyAllAuthorizations(), null)
    private val call = NativeToolCall("fixture", tool.definition.name, "{}")
    private suspend fun run() = executor.execute(call, RunPolicy("Read local time"), null) { starts++ }

    @Test fun permissionRefusalNeverMarksTheToolStartedButLegitimateReadDoes() = runBlocking {
        permission = ToolPermission.FORBIDDEN
        val denied = run()
        assertFalse(denied.success)
        assertEquals(0, starts)
        assertEquals(0, executions)
        permission = ToolPermission.READ_ONLY
        assertTrue(run().success)
        assertEquals(1, starts)
        assertEquals(1, executions)
    }

    @Test fun revokedWorkLeaseCannotMarkOrExecuteTheTool() = runBlocking {
        val failure = withContext(WorkLease { false }) { runCatching { run() }.exceptionOrNull() }
        assertTrue(failure is CancellationException)
        assertEquals(0, starts)
        assertEquals(0, executions)
    }
}
