package org.ecangi.agent.iaaa.actions

import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ActionLogTest {
    @get:Rule val folder = TemporaryFolder()
    private fun file() = File(folder.root, "actions/actions.json")
    private fun entry(at: Long, reads: Boolean = false) = ActionEntry(at, "set_alarm", "slack", "mine", reads,
        ActionEntry.Source.HIS_APPROVAL, ActionEntry.End.DONE, "", 1_500)

    @Test fun `what is added is read back whole after a restart, newest first`() {
        ActionLog(file()).apply { add(entry(1)); add(entry(2)) }
        assertEquals(listOf(entry(2), entry(1)), ActionLog(file()).all())
        assertEquals(emptyList<ActionEntry>(), ActionLog(File(folder.root, "none.json")).all())
    }

    @Test fun `looks at data leave before anything that changed something`() {
        val mixed = (1L..600).map { entry(it, reads = it % 2 == 0L) }
        val kept = ActionLog.bounded(mixed)
        assertEquals(ActionLog.MOST_READS, kept.count { it.reads })
        assertEquals(300, kept.count { !it.reads })
        assertEquals(600, kept.last().at)
        assertEquals(ActionLog.MOST, ActionLog.bounded((1L..900).map { entry(it) }).size)
    }

    @Test fun `an unreadable record is not an empty one and is not written over`() {
        file().apply { parentFile!!.mkdirs(); writeText("{broken") }
        ActionLog(file()).add(entry(1))
        assertThrows(Exception::class.java) { ActionLog(file()).all() }
        assertTrue(file().readText() == "{broken")
    }

    @Test fun `two at once lose nothing`() {
        val pool = Executors.newFixedThreadPool(4)
        pool.invokeAll((1L..40).map { n -> Callable { ActionLog(file()).add(entry(n)) } }).forEach { it.get() }
        pool.shutdown()
        assertEquals(40, ActionLog(file()).all().size)
    }
}
