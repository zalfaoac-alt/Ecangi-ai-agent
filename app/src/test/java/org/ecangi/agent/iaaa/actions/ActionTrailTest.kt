package org.ecangi.agent.iaaa.actions

import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ActionTrailTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var log: ActionLog
    @Before fun open() { log = ActionLog(File(folder.root, "a.json")); ActionLog.current = log }
    @After fun close() { ActionLog.current = null }

    private val call = NativeToolCall("1", "forget", """{"key":"x"}""")
    private fun done(output: String = """{"ok":true}""") = ToolExecutionRecord("1", "forget", true, output)
    private suspend fun follow(work: suspend () -> ToolExecutionRecord) =
        ActionTrail.follow(call, ToolPermission.APPROVAL_REQUIRED, work = work)

    @Test fun `the record says on whose word it ran`() = runBlocking {
        follow { done() }
        follow { kotlin.coroutines.coroutineContext[ActionTrail]!!.approved("mail"); done() }
        withContext(PhoneIntents.Unattended) { follow { done() } }
        ActionTrail.follow(call, null, task = true) { done() }
        assertEquals(listOf(ActionEntry.Source.HIS_TASK, ActionEntry.Source.WITHOUT_HIM,
            ActionEntry.Source.HIS_APPROVAL, ActionEntry.Source.HIS_MESSAGE), log.all().map { it.source })
        assertEquals("mail", log.all()[2].account)
    }

    @Test fun `a stopped and a broken call are kept too and still end as they did`() {
        assertThrows(CancellationException::class.java) {
            runBlocking { follow { throw CancellationException("stop") } } }
        assertThrows(IllegalStateException::class.java) { runBlocking { follow { error("private words") } } }
        assertEquals(listOf(ActionEntry.End.FAILED, ActionEntry.End.STOPPED), log.all().map { it.end })
        assertEquals("TOOL_FAILED", log.all().first().code)
    }

    @Test fun `a record that cannot be written changes nothing for him`() = runBlocking {
        File(folder.root, "a.json").writeText("{broken")
        assertEquals(done(), follow { done() })
    }

    @Test fun `an approved card in a real run is recorded as his approval`() = runBlocking {
        val tool = object : NativeTool {
            override val definition = ToolDefinition("forget", "Delete", JSONObject("""{"type":"object"}"""))
            override suspend fun execute(arguments: JSONObject) = """{"ok":true}"""
        }
        val model = object : LLMProvider {
            var turns = 0
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) =
                if (turns++ == 0) ModelTurn(null, listOf(call)) else ModelTurn("done")
        }
        val card = SessionToolApproval()
        val yes = launch { card.pending.collect { p -> if (p != null) card.decide(p.id, true) } }
        NativeToolOrchestrator(model, listOf(tool), mapOf("forget" to ToolPermission.APPROVAL_REQUIRED), card,
            allowModules = false).run("forget x")
        yes.cancel()
        assertEquals(ActionEntry.Source.HIS_APPROVAL, log.all().single().source)
    }
}
