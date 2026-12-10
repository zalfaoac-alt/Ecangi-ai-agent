package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Build 770 owner incident: actual execution receipts must govern the visible answer. */
class ExecutionOutcomeGuardTest {
    private val question = "اكتب ملف PDF باسم Report.pdf"
    private val successClaim = "أُنشئ الملف بنجاح وجرى التحقق من قراءته."
    private fun envelope(answer: String) = JSONObject().put("mode", "chat")
        .put("answer", answer).put("citations", JSONArray()).toString()

    private class Script(private val calls: List<NativeToolCall>, private val answer: String) : LLMProvider {
        private var rounds = 0
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
            if (rounds++ == 0 && calls.isNotEmpty()) ModelTurn(null, calls) else ModelTurn(answer)
    }

    private fun call(id: String = "file1", name: String = "Report.pdf") =
        NativeToolCall(id, "save_to_file", JSONObject().put("filename", name).put("content", "test").toString())

    private suspend fun run(calls: List<NativeToolCall>, answer: String = successClaim,
                            output: (JSONObject) -> String): AgentAnswer {
        val tool = object : NativeTool {
            override val definition = ToolDefinition("save_to_file", "Save a PDF", JSONObject())
            override suspend fun execute(arguments: JSONObject): String = output(arguments)
        }
        val approval = object : ToolAuthorization {
            override suspend fun approved(call: NativeToolCall, arguments: JSONObject) = true
        }
        return NativeToolOrchestrator(Script(calls, envelope(answer)), listOf(tool),
            mapOf("save_to_file" to ToolPermission.APPROVAL_REQUIRED), approval, allowModules = false)
            .run(question, envelopeMode = true)
    }

    private fun visible(answer: AgentAnswer): String = JSONObject(answer.text).getString("answer")

    @Test fun exceptionMustNotBecomeSuccessfulCreationOrVerification() = runBlocking {
        val result = run(listOf(call())) { throw IllegalArgumentException("fixture failure") }
        assertEquals("TOOL_FAILED:IllegalArgumentException", result.toolResults.single().output)
        assertFalse(result.toolResults.single().success)
        val display = visible(result)
        assertFalse("The model's false claim reached the answer", display.contains(successClaim))
        assertTrue("The actual failure must be reported", display.contains("فشل") || display.contains("لم"))
    }

    @Test fun structuredFailureCannotBecomeSuccessfulCreation() = runBlocking {
        val result = run(listOf(call())) { """{"saved":false,"error":"write failed"}""" }
        assertFalse(result.toolResults.single().success)
        val display = visible(result)
        assertFalse(display.contains(successClaim))
        assertTrue(display.contains("فشل") || display.contains("لم"))
    }

    @Test fun noToolCallCannotBecomeCompletedFileCreation() = runBlocking {
        val result = run(emptyList()) { error("No tool should run in this fixture") }
        assertTrue(result.toolResults.isEmpty())
        val display = visible(result)
        assertFalse(display.contains(successClaim))
        assertTrue(display.contains("لم") || display.contains("غير"))
    }

    @Test fun savedFileWithoutReadBackCannotBeCalledVerified() = runBlocking {
        val result = run(listOf(call())) { """{"saved":true,"filename":"Report.pdf","bytes":123,"readBack":false}""" }
        val display = visible(result)
        assertFalse(display.contains(successClaim))
        assertTrue(display.contains("حفظ") || display.contains("حُفظ"))
        assertTrue(display.contains("لم") || display.contains("غير") || display.contains("تعذ"))
    }

    @Test fun oneFailedWriteCannotBecomeAllFilesCompleted() = runBlocking {
        val claim = "أُنشئت جميع الملفات بنجاح وجرى التحقق منها."
        val result = run(listOf(call(), call("file2", "Second.pdf")), claim) { args ->
            if (args.getString("filename") == "Second.pdf") throw IllegalArgumentException("fixture")
            """{"saved":true,"filename":"Report.pdf","bytes":123,"readBack":true}"""
        }
        assertEquals(listOf(true, false), result.toolResults.map { it.success })
        val display = visible(result)
        assertFalse(display.contains(claim))
        assertTrue(display.contains("Report.pdf"))
        assertTrue(display.contains("فشل") || display.contains("لم"))
    }

    @Test fun genuineSavedAndReadBackReceiptAllowsTruthfulConfirmation() = runBlocking {
        val result = run(listOf(call())) { """{"saved":true,"filename":"Report.pdf","bytes":123,"readBack":true}""" }
        assertTrue(result.toolResults.single().success)
        val display = visible(result)
        assertTrue(display.contains("حفظ") || display.contains("حُفظ") || display.contains("أُنشئ"))
        assertTrue(display.contains("التحقق") || display.contains("القراءة") || display.contains("قراء"))
    }
}
