package org.ecangi.agent.iaaa.composio

import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** Fixture-only checks of the Gmail intent decisions: what maps, what is refused and why. */
class GmailIntentBranchesTest {
    private val listing = GmailIntentLookup.HISTORY + """{"gmail_listed_messages":[""" +
        """{"n":1,"message_id":"first_id","thread_id":"thread_one"},""" +
        """{"n":2,"message_id":"second_id","thread_id":"thread_two"}]}"""
    private val history = listOf("assistant" to listing)

    private fun read(args: String, context: List<Pair<String, String>> = history): NativeToolCall? =
        GmailReadMapping.map(NativeToolCall("call-id", GmailIntentExecution.NAME, args), context)

    private fun write(name: String, args: String): NativeToolCall? =
        GmailWriteIntent.map(NativeToolCall("call-id", name, args))

    @Test fun listAndSearchMapOnlyWithBoundedArguments() {
        assertEquals(10, JSONObject(read("""{"kind":"list"}""")!!.arguments).getInt("max_results"))
        assertEquals(5, JSONObject(read("""{"kind":"list","max_results":5}""")!!.arguments).getInt("max_results"))
        val search = read("""{"kind":"search","query":"from:owner"}""")!!
        assertEquals(GmailTools.LIST, search.name)
        assertEquals("from:owner", JSONObject(search.arguments).getString("query"))
        for (bad in listOf(
            """{"kind":"list","max_results":0}""", """{"kind":"list","max_results":21}""",
            """{"kind":"list","max_results":"5"}""", """{"kind":"list","query":"x"}""",
            """{"kind":"search"}""", """{"kind":"search","query":"  "}""",
            """{"kind":"search","query":"a${'\u0007'}b"}""", """{"kind":"search","query":"x","position":1}""",
            """{"query":"x"}""", """{"kind":"other"}""", "not json")) {
            assertNull(bad, read(bad))
        }
        assertNull(read("""{"kind":"search","query":"${"q".repeat(301)}"}"""))
    }

    @Test fun openAndThreadResolveOnlyListedTargets() {
        val first = read("""{"kind":"open","position":1}""")!!
        assertEquals(GmailTools.OPEN, first.name)
        assertEquals("first_id", JSONObject(first.arguments).getString("message_id"))
        assertEquals("second_id", JSONObject(read("""{"kind":"open","last":true}""")!!.arguments).getString("message_id"))
        assertEquals("second_id",
            JSONObject(read("""{"kind":"open","message_id":"second_id"}""")!!.arguments).getString("message_id"))
        val thread = read("""{"kind":"thread","position":2}""")!!
        assertEquals(GmailTools.THREAD, thread.name)
        assertEquals("thread_two", JSONObject(thread.arguments).getString("thread_id"))
        for (bad in listOf("""{"kind":"open","position":3}""", """{"kind":"open","position":0}""",
            """{"kind":"open","message_id":"unlisted_id"}""", """{"kind":"open"}""",
            """{"kind":"open","position":1,"last":true}""")) {
            assertNull(bad, read(bad))
        }
        assertNull(read("""{"kind":"open","position":1}""", emptyList()))
    }

    @Test fun knownIdentifiersComeFromTheListingOrAnEarlierReadReceipt() {
        assertTrue(GmailIntentLookup.known("message_id", "first_id", history, emptyList()))
        assertTrue(GmailIntentLookup.known("thread_id", "thread_two", history, emptyList()))
        assertFalse(GmailIntentLookup.known("message_id", "other_id", history, emptyList()))
        assertFalse(GmailIntentLookup.known("message_id", null, history, emptyList()))
        assertFalse(GmailIntentLookup.known("message_id", " ", history, emptyList()))
        val opened = ToolExecutionRecord("r1", GmailTools.OPEN, true, receipt(GmailReadSummary.MESSAGE_SLUG,
            """{"message_id":"opened_id","thread_id":"opened_thread"}"""))
        assertTrue(GmailIntentLookup.known("message_id", "opened_id", emptyList(), listOf(opened)))
        val thread = ToolExecutionRecord("r2", GmailTools.THREAD, true, receipt(GmailReadSummary.THREAD_SLUG,
            """{"messages":[{"message_id":"inner_id"}]}"""))
        assertTrue(GmailIntentLookup.known("message_id", "inner_id", emptyList(), listOf(thread)))
        assertFalse(GmailIntentLookup.known("message_id", "inner_id", emptyList(), listOf(opened)))
        val failed = opened.copy(success = false)
        assertFalse(GmailIntentLookup.known("message_id", "opened_id", emptyList(), listOf(failed)))
        val wrongSlug = ToolExecutionRecord("r3", GmailTools.OPEN, true, receipt(GmailReadSummary.THREAD_SLUG,
            """{"message_id":"opened_id"}"""))
        assertFalse(GmailIntentLookup.known("message_id", "opened_id", emptyList(), listOf(wrongSlug)))
        val noData = ToolExecutionRecord("r4", GmailTools.OPEN, true, """{"success":true}""")
        assertFalse(GmailIntentLookup.known("message_id", "opened_id", emptyList(), listOf(noData)))
    }

    private fun receipt(slug: String, data: String) = """{"success":true,"read_only":true,"toolkit":"gmail",""" +
        """"slug":"$slug","result_type":"completed","data":$data}"""

    @Test fun sendAndReplyRefuseEverythingExceptExactSafeFields() {
        val body = """Line\n\ttwo"""
        val send = """{"recipient_email":"owner@example.test","subject":"Hello","body":"$body"}"""
        assertNotNull(write(GmailWriteIntent.SEND, send))
        val reply = """{"recipient_email":"owner@example.test","thread_id":"thread_fixture","message_body":"Hi"}"""
        assertNotNull(write(GmailWriteIntent.REPLY, reply))
        assertNull(write("gmail_other", send))
        assertNull(write(GmailWriteIntent.SEND, "not json"))
        val tooLong = "a".repeat(320) + "@example.test"
        for (bad in listOf(
            send.replace("owner@example.test", tooLong), send.replace("owner@example.test", "owner.example.test"),
            send.replace("\"subject\":\"Hello\"", "\"subject\":7"), send.replace("Line", "Li${'\u0007'}ne"),
            send.replace(body, ""))) {
            assertNull(bad, write(GmailWriteIntent.SEND, bad))
        }
        assertNull(write(GmailWriteIntent.REPLY, reply.replace("thread_fixture", "bad id!")))
        assertNull(write(GmailWriteIntent.REPLY, reply.replace("\"thread_id\":\"thread_fixture\"", "\"thread_id\":5")))
    }

    @Test fun replyAttachmentsMustBeRelativeFilesInTheTwoAppFolders() {
        fun reply(name: String) = """{"recipient_email":"owner@example.test","thread_id":"thread_fixture",""" +
            """"message_body":"Hi","attachment_filename":$name}"""
        for (ok in listOf("\"report.pdf\"", "\"created/report.pdf\"", "\"agent_outputs/notes.txt\"")) {
            assertNotNull(ok, write(GmailWriteIntent.REPLY, reply(ok)))
        }
        for (bad in listOf("\"/abs/report.pdf\"", "\"other/report.pdf\"", "\"created/..\"", "\"created/\"",
            "\"created/a/b.pdf\"", "42")) {
            assertNull(bad, write(GmailWriteIntent.REPLY, reply(bad)))
        }
    }

    @Test fun answerTextHelpersHideIdentifiersAndReportLimits() {
        val data = JSONObject("""{"message_id":"m1","thread_id":"t1","reply_address":"a@example.test","subject":"S",
            "messages":[{"message_id":"m2","thread_id":"t2","reply_address":"b@example.test","subject":"T"}]}""")
        val clean = GmailIntentText.withoutIdentifiers(data)
        assertFalse(clean.has("message_id"))
        assertFalse(clean.has("reply_address"))
        assertEquals("S", clean.getString("subject"))
        val row = clean.getJSONArray("messages").getJSONObject(0)
        assertFalse(row.has("thread_id"))
        assertEquals("T", row.getString("subject"))
        assertTrue(data.has("message_id"))
        assertFalse(GmailIntentText.limited(JSONObject("{}")))
        for (limited in listOf("""{"body_truncated":true}""", """{"body_unavailable":true}""", """{"omitted":2}""",
            """{"more":true}""", """{"messages":[{"body_truncated":true}]}""",
            """{"messages":[{"body_unavailable":true}]}""")) {
            assertTrue(limited, GmailIntentText.limited(JSONObject(limited)))
        }
        assertFalse(GmailIntentText.limited(JSONObject("""{"messages":[{"subject":"x"}]}""")))
        assertEquals("ATTACHMENT_NOT_FOUND",
            GmailIntentText.errorCode(JSONObject("""{"error":{"code":"ATTACHMENT_NOT_FOUND"}}""")))
        assertNull(GmailIntentText.errorCode(JSONObject("""{"error":{"code":"bad code!"}}""")))
        assertNull(GmailIntentText.errorCode(JSONObject("{}")))
        assertNull(GmailIntentText.errorCode(null))
        assertEquals("ar", GmailIntentText.local("مرحبا", "ar", "fr", "en"))
        assertEquals("fr", GmailIntentText.local("le courrier de la semaine est dans une boîte", "ar", "fr", "en"))
        assertEquals("en", GmailIntentText.local("Read the mail", "ar", "fr", "en"))
    }

    @Test fun listedMessagesShowWhyTheListIsIncomplete() {
        fun text(data: String) = GmailReadSummary.localText(JSONObject("""{"data":$data}"""), "Show my mail",
            ZoneId.of("UTC"))
        assertTrue(text("""{"messages":[]}""").contains("No matching messages."))
        assertTrue(text("""{"messages":[],"omitted":3}""").contains("Message details are unavailable."))
        assertTrue(text("""{"messages":[],"omitted":3}""").contains("Some messages are not shown."))
        assertTrue(GmailReadSummary.localText(JSONObject("{}"), "Show my mail", ZoneId.of("UTC"))
            .contains("no displayable message data"))
        val rows = (1..10).joinToString(",") { """{"sender":"Sender $it","subject":"Subject $it"}""" }
        val full = text("""{"messages":[$rows],"more":true}""")
        assertTrue(full.contains("1. Sender 1 | Subject 1"))
        assertTrue(full.contains("More messages match"))
        assertFalse(text("""{"messages":[{"sender":"One","subject":"Only"}],"more":true}""").contains("More messages"))
    }

    @Test fun openedHistoryKeepsContextualIdentifiersOnly() {
        val message = JSONObject(receipt(GmailReadSummary.MESSAGE_SLUG,
            """{"message_id":"opened_id","thread_id":"opened_thread","sender":"Ann","subject":"Plan"}"""))
        val kept = GmailReadSummary.openedHistory(message)!!
        assertTrue(kept.contains("opened_id"))
        assertTrue(kept.contains("opened_thread"))
        assertNull(GmailReadSummary.openedHistory(JSONObject("""{"slug":"x"}""")))
        assertNull(GmailReadSummary.openedHistory(JSONObject(receipt(GmailReadSummary.THREAD_SLUG, "{}"))))
        assertNull(GmailReadSummary.openedHistory(JSONObject(receipt(GmailReadSummary.THREAD_SLUG,
            """{"messages":[]}"""))))
    }

    @Test fun writeEndingsNeverClaimMoreThanGmailConfirmed() {
        val provider = object : org.ecangi.agent.iaaa.LLMProvider {
            override suspend fun complete(messages: org.json.JSONArray, tools: org.json.JSONArray,
                                          toolChoice: String): org.ecangi.agent.iaaa.ModelTurn =
                error("A write ending must not call the model")
        }
        val proposal = NativeToolCall("p1", GmailWriteIntent.SEND, "{}")
        fun ending(record: ToolExecutionRecord, envelope: Boolean = false) = GmailIntentFinish.finishWrite(proposal,
            record, GmailEnding(listOf(record), provider, "Send the mail", 1, envelope))
        val unknown = ending(ToolExecutionRecord("w1", ComposioExecutionTool.NAME, true,
            """{"result_type":"OUTCOME_UNKNOWN"}"""))!!
        assertTrue(unknown.text.contains("Send outcome unknown"))
        val plain = ending(ToolExecutionRecord("w2", ComposioExecutionTool.NAME, true, """{"success":true}"""))!!
        assertTrue(plain.text.contains("Gmail did not confirm sending."))
        val denied = ending(ToolExecutionRecord("w5", ComposioExecutionTool.NAME, false,
            """{"success":false,"error":{"code":"DENIED_OR_TIMED_OUT"}}"""))!!
        assertTrue(denied.text.contains("Nothing was sent"))
        val wrapped = ending(ToolExecutionRecord("w3", ComposioExecutionTool.NAME, false, "{}"), envelope = true)!!
        assertEquals("chat", JSONObject(wrapped.text).getString("mode"))
        assertNull(GmailIntentFinish.finishWrite(NativeToolCall("p2", "gmail_list", "{}"),
            ToolExecutionRecord("w4", GmailTools.LIST, true, "{}"),
            GmailEnding(emptyList(), provider, "q", 1, false)))
        val direct = NativeToolCall("p3", ComposioExecutionTool.NAME, """{"tool_slug":"${GmailWriteIntent.REPLY_SLUG}",""" +
            """"arguments":{"attachment_filename":"a.txt"}}""")
        assertTrue(GmailIntentFinish.isDirectReply(direct))
        assertFalse(GmailIntentFinish.isDirectReply(NativeToolCall("p4", ComposioExecutionTool.NAME, "{}")))
    }
}
