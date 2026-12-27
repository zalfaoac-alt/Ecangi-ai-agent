package org.ecangi.agent.iaaa.actions

import java.io.File
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.actions.ActionUndo.Outcome
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ActionUndoTest {
    @get:Rule val folder = TemporaryFolder()
    private val log by lazy { ActionLog(File(folder.root, "actions.json")) }
    private val undone = mutableListOf<List<String>>()

    private fun entry(at: Long, tool: String, vararg ids: String, reads: Boolean = false,
                      end: ActionEntry.End = ActionEntry.End.DONE) =
        ActionEntry(at, tool, "", "", reads, ActionEntry.Source.HIS_MESSAGE, end, "", 0, ids.toList())

    private fun undo(answer: Outcome = Outcome.UNDONE) =
        ActionUndo(log, mapOf("remind_at" to { ids -> undone += ids; answer },
        "remember" to { ids -> undone += ids; answer }))

    @Test fun `the last action is taken back, then the one before it`() = runBlocking {
        listOf(entry(1, "remember", "m"), entry(2, "remind_at", "r"), entry(3, "read_calendar", reads = true),
            entry(4, "open_app"), entry(5, "remind_at", end = ActionEntry.End.FAILED),
            entry(6, ActionUndo.TOOL)).forEach(log::add)
        assertEquals("remind_at", undo().last().entry?.tool)
        assertEquals("remember", undo().last().entry?.tool)
        assertEquals(listOf(listOf("r"), listOf("m")), undone)
        assertEquals(Outcome.NOTHING, undo().last().outcome)
        assertTrue(log.all().first { it.at == 2L }.undone > 0)
    }

    @Test fun `an action without a way back is said to have none, and no older one is touched in its place`() =
        runBlocking {
        log.add(entry(1, "remind_at", "r")); log.add(entry(2, "dial"))
        val result = undo().last()
        assertEquals(Outcome.NOT_POSSIBLE, result.outcome)
        assertEquals("dial", result.entry?.tool)
        assertTrue(undone.isEmpty())
    }

    @Test fun `what was not proven is not marked as taken back`() = runBlocking {
        log.add(entry(1, "remind_at", "r"))
        listOf(Outcome.FAILED, Outcome.TOO_LATE).forEach { assertEquals(it, undo(it).last().outcome) }
        val broken = ActionUndo(log, mapOf("remind_at" to { _ -> error("disk") }))
        assertEquals(Outcome.FAILED, broken.last().outcome)
        assertEquals(0L, log.all().single().undone)
        assertTrue(undo().possible(log.all().single()))
    }

    @Test fun `two presses at once take it back once`() = runBlocking {
        val e = entry(1, "remind_at", "r").also(log::add)
        val ends = List(8) { async(kotlinx.coroutines.Dispatchers.IO) { undo().undo(e) } }.awaitAll()
        assertEquals(1, ends.count { it == Outcome.UNDONE })
        assertEquals(1, undone.size)
        assertFalse(undo().possible(log.all().single()))
    }

    @Test fun `the chat hears success only when it was undone`() = runBlocking {
        log.add(entry(1, "remind_at", "r"))
        val failed = JSONObject(ActionUndo.Tool { undo(Outcome.TOO_LATE) }.execute(JSONObject()))
        assertTrue(failed.has("error"))
        assertEquals("TOO_LATE", failed.getString("outcome"))
        val done = JSONObject(ActionUndo.Tool { undo() }.execute(JSONObject()))
        assertEquals(true, done.getBoolean("ok"))
        assertEquals("remind_at", done.getString("action"))
    }

    @Test fun `only ids are kept for the way back, and only when the action succeeded`() {
        fun ids(tool: String, output: String, args: String = "{}", ok: Boolean = true) =
            ActionUndo.reference(ToolExecutionRecord("1", tool, ok, output), JSONObject(args))
        assertEquals(listOf("a1"), ids("remind_at", """{"id":"a1"}"""))
        assertEquals(emptyList<String>(), ids("remind_at", """{"id":"a1"}""", """{"id":"a1","when":"x"}"""))
        assertEquals(emptyList<String>(), ids("remind_at", """{"id":"a1"}""", ok = false))
        assertEquals(listOf("n", "o"), ids("remember", """{"id":"n","replaced":["o"]}"""))
        assertEquals(listOf("x", "y"), ids("forget", """{"removed":2,"ids":["x","y"]}"""))
        assertEquals(listOf("t"), ids("overnight_add", """{"task_id":"t"}"""))
        assertEquals(emptyList<String>(), ids("overnight_add", """{"task_id":"t"}""", """{"resume_task_id":"t"}"""))
        assertEquals(listOf("k"), ids("task_start", """{"taskId":"k"}"""))
        assertEquals(emptyList<String>(), ids("task_start", """{"taskId":"free words here"}"""))
        assertEquals(emptyList<String>(), ids("dial", """{"id":"a1"}"""))
    }
}
