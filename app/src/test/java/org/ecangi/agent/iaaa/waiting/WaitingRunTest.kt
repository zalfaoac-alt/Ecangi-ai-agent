package org.ecangi.agent.iaaa.waiting

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.DenyAllAuthorizations
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WaitingRunTest {
    @get:Rule val tmp = TemporaryFolder()
    private val store by lazy { WaitingActions(File(tmp.root, "w.json")) }
    private val ran = mutableListOf<String>()
    private val dial = object : NativeTool {
        override val definition = ToolDefinition("dial", "d", JSONObject("""{"type":"object","properties":{"number":{"type":"string"}},"required":["number"]}"""))
        override suspend fun execute(arguments: JSONObject): String {
            assertNull("he is there now", kotlin.coroutines.coroutineContext[PhoneIntents.UnattendedKey])
            ran += arguments.getString("number"); return """{"ok":true}"""
        }
    }
    private fun run(stopped: Boolean = false, known: Boolean = true) = WaitingRun(store,
        { if (known) mapOf("dial" to (dial to ToolPermission.APPROVAL_REQUIRED)) else emptyMap() },
            DenyAllAuthorizations()) { stopped }

    @Test fun hisYesRunsItOnceExactlyAsHeSawIt() = runBlocking {
        val item = store.add("dial", JSONObject("""{"number":"03"}"""), "اتصل", emptyList())!!
        assertTrue(run().run(item.id)!!.success)
        assertNull(run().run(item.id)); assertEquals(listOf("03"), ran); assertTrue(store.all().isEmpty())
    }

    @Test fun whatNeverStartedWaitsAgain() = runBlocking {
        val item = store.add("dial", JSONObject("""{"number":"03"}"""), "اتصل", emptyList())!!
        assertEquals("STOPPED_BY_OWNER", run(stopped = true).run(item.id)!!.output)
        assertFalse(run(known = false).run(item.id)!!.success)
        assertEquals(listOf(item), store.all()); assertTrue(ran.isEmpty())
    }
}
