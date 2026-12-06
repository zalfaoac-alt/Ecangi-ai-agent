package org.ecangi.agent.iaaa

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ReturnedToolResultTest {
    private fun returned(tool: String, output: String) =
        ReturnedToolResult.record(NativeToolCall("call", tool, "{}"), output)

    @Test fun explicitNativeFailuresAreNotSuccessEvenWhenTheToolReturnsNormally() {
        val errors = listOf(
            "read_document" to """{"status":"error","reason":"unreadable"}""",
            "open_app" to """{"ok":false,"error":{"code":"NOT_FOUND"}}""",
            "read_web_page" to """{"success":false,"httpCode":403}""",
            "create_document" to """{"saved":false}""",
            "web_search" to """{"error":"timeout","results":[]}"""
        )
        errors.forEach { (tool, receipt) ->
            val result = returned(tool, receipt)
            assertFalse(tool, result.success)
            assertTrue(tool, result.transportSuccess)
            assertEquals(receipt, result.output)
        }
    }

    @Test fun normalResultsAndNestedUserTextAreNotMistakenForReceiptErrors() {
        assertTrue(returned("arithmetic", """{"result":4}""").success)
        assertTrue(returned("read_saved_file", """{"content":"status: error","metadata":{"error":"quoted data"}}""").success)
        assertTrue(returned("read_saved_file", """{"error":null,"content":"text"}""").success)
        assertTrue(returned("screen_tap", """{"ok":true,"gesture_completed":true}""").success)
        assertFalse(returned("screen_tap", """{"ok":true}""").success)
    }

    @Test fun missingMalformedAndIncompleteReceiptsAreNotReportedAsSuccessful() {
        val payloads = listOf(
            "open_app" to "",
            "open_app" to "done",
            "open_app" to "[]",
            "open_app" to "{}",
            "open_app" to """{"ok":true} trailing""",
            "open_app" to "{\"ok\":true}\u0000trailing",
            "open_app" to """{"ok":"true"}""",
            "arithmetic" to """{"ok":true}""",
            "arithmetic" to """{"result":"not a number"}""",
            "web_search" to """{"results":{}}""",
            "save_to_file" to """{"ok":true}"""
        )
        payloads.forEach { (tool, payload) ->
            val result = returned(tool, payload)
            assertFalse("$tool: $payload", result.success)
            assertTrue("transport completed", result.transportSuccess)
            assertEquals("preserve evidence for independent classification", payload, result.output)
        }
    }

    @Test fun recognizedReceiptsDoNotNeedAGenericOkFlagForSuccessfulReads() {
        assertTrue(returned("web_search", """{"results":[]}""").success)
        assertTrue(returned("read_web_page", """{"success":true,"text":"Public fixture"}""").success)
        assertTrue(returned("read_saved_file", """{"filename":"empty.txt","content":""}""").success)
        assertTrue(returned("save_to_file", """{"saved":true,"filename":"example.txt"}""").success)
    }

    @Test fun failedPayloadStillTaintsPrivateContextButNeverTrustsItsLinks() {
        val policy = RunPolicy("Remember this context")
        policy.observe("recall", returned("recall", """{"status":"error","entries":[{"value":"Private fixture"}]}"""))
        policy.observe("web_search", returned("web_search",
            """{"success":false,"results":[{"url":"https://fixture.example/partial"}]}"""))
        assertFalse(policy.autoApproves("remember"))
        assertTrue(policy.urlNeedsApproval("read_web_page",
            JSONObject().put("url", "https://fixture.example/partial")))
    }
}
