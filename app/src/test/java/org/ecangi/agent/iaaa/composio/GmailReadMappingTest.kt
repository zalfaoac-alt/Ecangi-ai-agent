package org.ecangi.agent.iaaa.composio
import org.ecangi.agent.iaaa.NativeToolCall
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Test
import org.json.JSONObject
class GmailReadMappingTest {
    @Test fun aModelCannotInjectAnOpaqueProviderPageTokenOrAnUnobservedThread() {
        val history = listOf("assistant" to (GmailIntentLookup.HISTORY +
            """{"gmail_listed_messages":[{"n":1,"thread_id":"known_thread"}]}"""))
        fun map(args: String) = GmailReadMapping.map(NativeToolCall("fixture", GmailIntentExecution.NAME, args), history)
        assertNull(map("""{"kind":"search","query":"fixture","page_token":"untrusted"}"""))
        assertNull(map("""{"kind":"awaiting","page_token":"untrusted"}"""))
        assertNull(map("""{"kind":"thread","thread_id":"unobserved_thread"}"""))
        val actual = requireNotNull(map("""{"kind":"thread","position":1}"""))
        assertEquals(GmailTools.THREAD, actual.name)
        assertEquals("known_thread", JSONObject(actual.arguments).getString("thread_id"))
    }
}
