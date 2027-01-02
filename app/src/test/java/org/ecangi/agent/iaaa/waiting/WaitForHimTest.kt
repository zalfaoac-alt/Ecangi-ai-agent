package org.ecangi.agent.iaaa.waiting

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WaitForHimTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun anActIsKeptWholeWithHisOrderAndNothingIsApproved() = runBlocking {
        val store = WaitingActions(File(tmp.root, "w.json"))
        val absent = WaitForHim(store)
        suspend fun ask(tool: String) = withContext(PhoneIntents.Owner("أرسل التقرير")) { absent.refusalCode(NativeToolCall("1", tool, "{}"), JSONObject("""{"a":"b"}""")) }
        assertEquals(WaitingActions.CODE, ask("composio_execute"))
        assertEquals("أرسل التقرير" to """{"a":"b"}""", store.all().single().let { it.said to it.arguments }); assertEquals(1, absent.kept)
        listOf("screen_tap", "factory_reset", "web_search", "open_app").forEach {
            assertEquals(it, "APPROVAL_REQUIRED_OR_DENIED", ask(it)) }
        assertEquals(1, store.all().size)
        assertFalse(absent.approved(NativeToolCall("1", "dial", "{}"), JSONObject()))
    }
}
