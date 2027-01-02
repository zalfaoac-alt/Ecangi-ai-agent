package org.ecangi.agent.iaaa

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test fun anythingThatIsNotAReceiptObjectNeverCountsAsSuccess() {
        listOf("saved", "Done! The file was written.", "[1,2,3]", "{\"ok\":true}{\"ok\":true}", "", "{\"ok\":true",
            "null")
            .forEach { out ->
                val r = returned("save_to_file", out)
                assertFalse("'$out' is not a receipt", r.success)
                assertTrue(r.transportSuccess)
                assertEquals(out, r.output)
            }
    }

    @Test fun normalResultsAndNestedUserTextAreNotMistakenForReceiptErrors() {
        assertTrue(returned("arithmetic", """{"result":4}""").success)
        assertTrue(returned("read_saved_file", """{"content":"status: error","metadata":{"error":"quoted data"}}""").success)
        assertTrue(returned("read_saved_file", """{"error":null,"content":"text"}""").success)
        assertTrue(returned("screen_tap", """{"ok":true,"gesture_completed":true}""").success)
        assertFalse(returned("screen_tap", """{"ok":true}""").success)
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

    @Test fun connectorReadDataStaysInTheNativeReceiptAndOutOfTheModel() {
        val record = ReturnedToolResult.record("mail", "composio_execute",
            """{"success":true,"slug":"GMAIL_FETCH_EMAILS","toolkit":"gmail","result_type":"completed","read_only":true,"data":{"messages":[{"subject":"private fixture"}]}}""")
        assertTrue(record.success)
        val sent = org.json.JSONObject(ReturnedToolResult.modelOutput(record))
        assertEquals("completed", sent.getString("result_type"))
        assertFalse(sent.has("data"))
        assertFalse(sent.toString().contains("private fixture"))
        assertTrue(record.output.contains("private fixture"))
    }

    @Test fun gmailListDataStaysOutOfTheModelButOneOpenedMessageReachesItToBeSummarised() {
        val list = ReturnedToolResult.record("l", "gmail_list",
            """{"success":true,"slug":"GMAIL_FETCH_EMAILS","toolkit":"gmail","result_type":"completed","read_only":true,"data":{"messages":[{"subject":"private fixture"}]}}""")
        assertFalse(ReturnedToolResult.modelOutput(list).contains("private fixture"))
        val open = ReturnedToolResult.record("o", "gmail_open",
            """{"success":true,"slug":"GMAIL_FETCH_MESSAGE_BY_MESSAGE_ID","toolkit":"gmail","result_type":"completed","read_only":true,"data":{"untrusted_body":"opened fixture"}}""")
        assertTrue(ReturnedToolResult.modelOutput(open).contains("opened fixture"))
    }

    @Test fun oversizedNonFileReceiptsCannotBecomeBrokenJsonWithoutDisclosure() {
        val body = JSONObject().put("ok", true).put("data", "a\"b".repeat(4000)).toString()
        val r = returned("synthetic", body)
        val sent = ReturnedToolResult.modelOutput(r)
        assertTrue(sent.length <= 8000)
        val receipt = JSONObject(sent)
        assertTrue(receipt.optBoolean("model_payload_truncated"))
        assertEquals(body, r.output)
    }


    @Test fun aConnectorReceiptCrossesTheModelBoundaryOnlyAfterPrivateDataIsRemovedEvenWhenOversized() {
        val secret = "synthetic private result not for the model"
        val raw = JSONObject().put("success", true).put("data", JSONObject().put("text", secret))
            .put("fixture_metadata", "m".repeat(12000)).toString()
        val original = returned("composio_execute", raw)
        val sent = ReturnedToolResult.modelOutput(original)
        assertTrue(JSONObject(sent).getBoolean("model_payload_truncated"))
        assertFalse(secret in sent)
        assertTrue(secret in original.output)
        assertTrue(sent.length <= 8000)
    }


    @Test fun malformedPrivateConnectorReceiptNeverReturnsItsRawPayloadToTheModel() {
        val marker = "SYNTHETIC_PRIVATE_FIXTURE"
        val data = "{\"data\":{\"message\":\"$marker\"}"
        for (tool in listOf("gmail_list", "composio_execute")) {
            val malformed = listOf(data, data + "} trailing", "$marker plain invalid receipt")
            for (raw in malformed) {
                val record = returned(tool, raw)
                assertFalse(record.success)
                assertEquals(raw, record.output)
                val projected = JSONObject(ReturnedToolResult.modelOutput(record))
                assertFalse(projected.toString().contains(marker))
                assertTrue(projected.getBoolean("data_not_sent_to_model"))
                assertEquals("error", projected.getString("status"))
            }
        }
    }

    /** His complaint: a long page was cut and the rest never read. The model now asks for the next part by position. */
    @Test fun aLongPageReachesTheModelWholePartByPartAndTheReceiptKeepsItAll() {
        val text = (1..9_000).joinToString("\n") { "line \"$it\" of the report" }
        fun receipt(from: Int) = org.json.JSONObject().put("success", true).put("url", "https://a.example/").put(
            "text", text)
            .apply { if (from > 0) put("from", from) }.toString()
        val read = StringBuilder()
        var from = 0
        var parts = 0
        while (true) {
            val record = ReturnedToolResult.record("p", "read_web_page", receipt(from))
            assertEquals(text, org.json.JSONObject(record.output).getString("text"))
            val sent = ReturnedToolResult.modelOutput(record)
            assertTrue(sent.length <= 64_000)
            val part = org.json.JSONObject(sent)
            read.append(part.getString("text"))
            parts++
            from = part.optInt("next_from", 0).takeIf { it > 0 } ?: break
        }
        assertEquals(text, read.toString())
        assertTrue(parts in 3..8)
    }

    /** Free exam ON5: his own wish was read as a broken tool. */
    @Test fun aLimitOfHisIsExplainedAndNotReadAsABrokenTool() {
        listOf("OUTSIDE_EVIDENCE_SCOPE", "OWNER_WANTS_A_PLAN_ONLY").forEach { code ->
            val told = ReturnedToolResult.modelOutput(ToolExecutionRecord("c", "web_search", false, code))
            assertTrue(told, told.startsWith("$code: he ") && "No tool is broken" in told)
        }
        assertEquals("UNAVAILABLE", ReturnedToolResult.modelOutput(ToolExecutionRecord("c", "web_search", false,
            "UNAVAILABLE")))
    }
}
