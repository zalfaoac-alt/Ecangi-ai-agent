package org.ecangi.agent.iaaa

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AutonomousCoreTest {
    @Test fun multiRoundToolResultIsSeenByModel() = runBlocking {
        var rounds = 0
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                rounds++
                return if (rounds == 1) ModelTurn(null,
                    listOf(NativeToolCall("call-1", "calculator_mock", "{}")))
                else {
                    val result = messages.getJSONObject(messages.length() - 1)
                    assertEquals("tool", result.getString("role"))
                    assertTrue(result.getString("content").contains("42"))
                    ModelTurn("Result: 42")
                }
            }
        }
        val tool = object : NativeTool {
            override val definition = ToolDefinition("calculator_mock", "Mock calculation",
                JSONObject("""{"type":"object","properties":{}}"""))
            override suspend fun execute(arguments: JSONObject) = "42"
        }
        val answer = NativeToolOrchestrator(provider, listOf(tool),
            mapOf("calculator_mock" to ToolPermission.READ_ONLY)).run("Calculate")
        assertEquals(2, answer.modelRounds)
        assertEquals("Result: 42", answer.text)
        assertTrue(answer.toolResults.single().success)
    }

    @Test fun saveToolWritesOnlyPrivateFiles() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val tool = SaveToFileNativeTool(app)
        val name = "save-test-${System.nanoTime()}.txt"
        val result = JSONObject(tool.execute(JSONObject().put("filename", name)
            .put("content", "Test result")))
        assertTrue(result.getBoolean("saved"))
        val saved = File(app.filesDir, "agent_outputs/$name")
        assertEquals("Test result", saved.readText())
        saved.delete()
        try {
            tool.execute(JSONObject().put("filename", "../escape.txt").put("content", "bad"))
            fail("Traversal must be rejected")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun saveToolCannotRunWithoutApproval() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val tool = SaveToFileNativeTool(app)
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                return if (messages.length() == 2) ModelTurn(null,
                    listOf(NativeToolCall("write-1", "save_to_file",
                        """{"filename":"should-not-exist.txt","content":"blocked"}""")))
                else ModelTurn("Not saved")
            }
        }
        val answer = NativeToolOrchestrator(provider, listOf(tool),
            mapOf("save_to_file" to ToolPermission.APPROVAL_REQUIRED)).run("Save")
        assertFalse(answer.toolResults.single().success)
        assertFalse(File(app.filesDir, "agent_outputs/should-not-exist.txt").exists())
    }
}
