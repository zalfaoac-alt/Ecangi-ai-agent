package org.ecangi.agent.iaaa.execution

import java.io.File
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.ecangi.agent.iaaa.notice.NoticeKind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** AUT-12, 13: what stops a task from outside is named, and what only he can lift is not tried again behind his back.
 * */
class TaskBlockerTest {
    @Before fun useFixtureKey() {
        DeviceKey.override = { SecretKeySpec(ByteArray(32) { 42 }, "AES") }
    }

    @After fun clearFixtureKey() { DeviceKey.override = null }

    @get:Rule val folder = TemporaryFolder()
    private val store by lazy { ExecutionStore(File(folder.root, "tasks.json")) }
    private var ran = 0
    private val env = TaskRunner.Env(attended = true, stopped = false, now = 1_000)

    private fun task(tool: String = "web_search"): String = store.create("goal", "words", listOf(
        ExecutionStore.Step("1", "a", tool, "{}", "c"), ExecutionStore.Step("2", "b", "web_search", "{}", "c"))).id
        .also { store.apply(it, TaskMachine.Event.QUEUE) }

    private fun run(id: String, output: String, ok: Boolean = false) = runBlocking {
        TaskRunner.advance(store, id, "w", env) { _, _ -> ran++; ok to output }
    }

    @Test fun `each outside reason is told apart`() {
        fun of(output: String, tool: String = "web_search") = TaskBlocker.of(tool, output)
        assertEquals(TaskBlocker.MODULE_OFF, of("UNKNOWN_TOOL: x is not available (module off?)"))
        assertEquals(TaskBlocker.ACCOUNT, of("""{"error":{"code":"CONNECTION_EXPIRED"}}"""))
        assertEquals(TaskBlocker.ACCOUNT, of("""{"error":{"code":"CONNECTION_REVOKED"}}"""))
        assertEquals(TaskBlocker.CREDIT, of("java.io.IOException: HTTP 402"))
        assertEquals(TaskBlocker.CREDIT, of("BUDGET_REACHED"))
        assertEquals(TaskBlocker.CREDIT, of("TOOL_FAILED:BudgetReached: 5.00"))
        assertEquals(TaskBlocker.KEY, of("HTTP 401"))
        assertEquals(TaskBlocker.SITE, of("HTTP 403", "read_web_page"))
        assertEquals(TaskBlocker.STORAGE, of("write failed: ENOSPC (No space left on device)"))
        assertEquals(TaskBlocker.SCREEN_CONTROL, of("accessibility service is off"))
        assertEquals(TaskBlocker.NETWORK, of("UnknownHostException: api"))
        assertEquals(TaskBlocker.SERVICE, of("SocketTimeoutException: timeout"))
        assertNull(of("HTTP 404 page not found"))
        assertNull("the words of a page are no status", of("chapter 402 of the book"))
        assertEquals(TaskBlocker.entries.size, TaskBlocker.entries.map { it.words() }.toSet().size)
    }

    @Test fun `an ended account leaves the task waiting for him, and it goes on where it stopped`() {
        val id = task()
        assertEquals(TaskRunner.Outcome.PAUSED, run(id, """{"ok":false,"error":{"code":"CONNECTION_EXPIRED"}}"""))
        val held = store.get(id)!!
        assertEquals(State.PAUSED, held.state)
        assertEquals(TaskBlocker.ACCOUNT, TaskBlocker.of(held))
        assertEquals(NoticeKind.NEEDS_YOU, TaskNotices.kind(held))
        assertTrue(TaskBlocker.ACCOUNT.words() in ExecutionTasks.message(held)!!)
        assertEquals("nothing runs again by itself", TaskRunner.Outcome.NOTHING, run(id, "x"))
        assertNull("and nothing wakes it", ExecutionTasks.nextWake(store.all(), 1_000))
        assertEquals(1, ran)
        store.apply(id, TaskMachine.Event.RESUME)
        assertEquals(TaskRunner.Outcome.STEP_DONE, run(id, """{"results":[{"url":"https://a.example"}]}""", ok = true))
        assertEquals(1, store.get(id)!!.next)
        assertNull(TaskBlocker.of(store.get(id)!!))
    }

    @Test fun `a refused step that changes something ends the task and says why`() {
        val id = task("save_to_file")
        assertTrue(runBlocking { TaskRunner.advance(store, id, "w", env) { _, _ ->
            error("not yet") } } == TaskRunner.Outcome.WAITING_APPROVAL)
        assertTrue(TaskRunner.approve(store, id, 1_000))
        assertEquals(TaskRunner.Outcome.FAILED, run(id, "MODULE_DISABLED"))
        val ended = store.get(id)!!
        assertEquals(TaskBlocker.MODULE_OFF, TaskBlocker.of(ended))
        assertTrue(TaskBlocker.MODULE_OFF.words() in ExecutionTasks.message(ended)!!)
    }

    @Test fun `one he paused himself names no blocker`() {
        val id = task()
        store.apply(id, TaskMachine.Event.PAUSE, "paused by the owner")
        val paused = store.get(id)!!
        assertNull(TaskBlocker.of(paused))
        assertEquals(NoticeKind.TASKS, TaskNotices.kind(paused))
    }

    @Test fun `a service that is down is tried a few times, never for ever`() {
        val id = task()
        val ends = (1..RetryPolicy.MAX_ATTEMPTS).map { n ->
            runBlocking { TaskRunner.advance(store, id, "w", env.copy(now = n * 10_000_000L)) { _, _ -> ran++;
                false to "HTTP 503" } }
        }
        assertEquals(TaskRunner.Outcome.FAILED, ends.last())
        assertEquals(RetryPolicy.MAX_ATTEMPTS, ran)
        assertEquals(TaskBlocker.SERVICE, TaskBlocker.of(store.get(id)!!))
        assertFalse(ends.dropLast(1).any { it != TaskRunner.Outcome.RETRY_LATER })
    }
}
