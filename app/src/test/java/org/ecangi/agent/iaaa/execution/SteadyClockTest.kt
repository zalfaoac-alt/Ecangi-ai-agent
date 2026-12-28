package org.ecangi.agent.iaaa.execution

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.spec.SecretKeySpec

/** AUT-R01: an approval of one operation is good for half an hour of real time, whatever the phone's date says. */
class SteadyClockTest {
    @get:Rule val tmp = TemporaryFolder()
    private val minute = 60_000L
    private var starts = 3
    private var on = 5 * minute
    private var known = true

    @Before fun setUp() {
        DeviceKey.override = { SecretKeySpec(ByteArray(32) { 42 }, "AES") }
        SteadyClock.read = { if (known) starts to on else null }
    }
    @After fun tearDown() { SteadyClock.read = { null }; DeviceKey.override = null }

    private val store by lazy { ExecutionStore(File(tmp.root, "tasks.json")) }
    private var ran = 0

    private fun open() = ExecutionStore(File(tmp.root, "tasks.json"))

    /** Read again as after a closed app. */
    private fun run(id: String, now: Long) = runBlocking {
        TaskRunner.advance(open(), id, "w", TaskRunner.Env(attended = true, stopped = false, now = now)) { _, _ ->
            ran++; true to """{"success":true}"""
        }
    }

    /** A task whose one step removes something, approved at [at]. */
    private fun approvedAt(at: Long): String {
        val id = store.create("احذف الملاحظة", "احذف الملاحظة", listOf(
            ExecutionStore.Step("1", "حذف", "forget", """{"id":"n1"}""", "none"))).id
        store.apply(id, TaskMachine.Event.QUEUE)
        assertEquals("it asks first", TaskRunner.Outcome.WAITING_APPROVAL, run(id, at))
        assertTrue(TaskRunner.approve(store, id, at))
        return id
    }

    @Test fun sinceCountsOnlyWithinOneStart() {
        val stamp = SteadyClock.stamp()
        on += 7; assertEquals(7L, SteadyClock.since(stamp))
        starts++; assertNull("another start", SteadyClock.since(stamp))
        starts--; on = 0; assertNull("never negative", SteadyClock.since(stamp))
        known = false; assertEquals("", SteadyClock.stamp()); assertNull(SteadyClock.since(stamp))
        listOf("", "3", "x:y", "1:2:3").forEach { assertNull(it, SteadyClock.since(it)) }
    }

    /** Dot, QF-01: a damaged stamp is no stamp, also when two good numbers are left in it. */
    @Test fun aDamagedStampIsNeverReadAsAGoodOne() {
        on = 200
        assertEquals(100L, SteadyClock.since("3:100"))
        listOf("3:invalid:100", "invalid:3:100", "3:100:invalid", "3::100", ":3:100", "3:100:", "3:", ":100", "3:100:5")
            .forEach { assertNull(it, SteadyClock.since(it)) }
    }

    @Test fun aClockMovedBackNeverStretchesAnApproval() {
        val at = 1_000 * minute
        val id = approvedAt(at)
        on += 40 * minute   // forty real minutes pass, but the date was moved back half an hour meanwhile
        assertEquals(TaskRunner.Outcome.WAITING_APPROVAL, run(id, at + 10 * minute));
            assertEquals("nothing was sent", 0, ran)
    }

    @Test fun aClockMovedBeforeTheApprovalAsksAgainEvenAfterARestart() {
        val at = 1_000 * minute
        val id = approvedAt(at); starts++; on = 0
        assertEquals(TaskRunner.Outcome.WAITING_APPROVAL, run(id, at - 1)); assertEquals(0, ran)
    }

    @Test fun aFreshApprovalStillRunsWithinItsTimeAndAfterARestart() {
        val at = 1_000 * minute
        val first = approvedAt(at); on += 10 * minute
        assertFalse(run(first, at + 10 * minute) == TaskRunner.Outcome.WAITING_APPROVAL); assertEquals(1, ran)
        val second = approvedAt(at); starts++; on = minute
        assertFalse(run(second, at + 10 * minute) == TaskRunner.Outcome.WAITING_APPROVAL); assertEquals(2, ran)
        assertTrue(store.get(second)!!.steps.single().approvedSteady.startsWith("3:"))
    }

    /** A record of an earlier version has no such stamp: the date judges alone, and never a date to come. */
    @Test fun anApprovalWithoutAStampIsJudgedByTheDate() {
        known = false
        val at = 1_000 * minute
        val step = store.get(approvedAt(at))!!.let { it to it.steps.single() }
        assertFalse(ExecutionPolicy.needsApproval(step.first, step.second, at + minute))
        assertTrue(ExecutionPolicy.needsApproval(step.first, step.second, at - minute))
        assertTrue(ExecutionPolicy.needsApproval(step.first, step.second, at + 31 * minute))
    }

    @Test fun aCorruptOrImpossibleNonemptyApprovalStampIsNotALegacyApproval() {
        val at = 1_000 * minute
        val task = store.get(approvedAt(at))!!
        val step = task.steps.single()
        for (stamp in listOf("3:broken:100", "3:-1", "999999999999:100", "3:${on + minute}")) {
            assertTrue(stamp, ExecutionPolicy.needsApproval(task, step.copy(approvedSteady = stamp), at + minute))
        }
        assertFalse(ExecutionPolicy.needsApproval(task, step, at + minute))
    }

    /** The date moved back must not leave a task waiting for a time that is now far away. */
    @Test fun aClockMovedBackDoesNotFreezeATask() {
        val at = 1_000 * minute
        val waiting = store.get(approvedAt(at))!!.copy(retryAt = at + 5 * minute)
        assertFalse(TaskRunner.retryDue(waiting, at)); assertTrue(TaskRunner.retryDue(waiting, at + 5 * minute))
        assertTrue(TaskRunner.retryDue(waiting, at - 500 * minute))
    }
}
