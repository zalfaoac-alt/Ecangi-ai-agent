package org.ecangi.agent.iaaa.progress

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorkLogTest {
    @get:Rule val folder = TemporaryFolder()
    private var time = 100L
    private fun log(name: String = "a") = WorkLog(File(folder.root, name)) { time }

    @Test fun everythingIsThereAgainAfterTheAppWasClosed() {
        val log = log()
        log.note(WorkLog.Kind.STARTED, "start", "Shipping prices")
        log.note(WorkLog.Kind.FOUND, "first", "Two lines closed", major = true)
        assertTrue(log.order(WorkLog.Wish.CHANGE, "  only Beirut "))
        log.said("so far")
        assertEquals(log.state(), log().state())
        assertEquals("only Beirut", log().state().orders.single().words)
        assertEquals(100L, log().state().started)
    }

    @Test fun aStepRunAgainAfterACutIsWrittenOnceButPassingStepsAreNot() {
        val log = log()
        assertTrue(log.note(WorkLog.Kind.PLANNED, "first"))
        assertFalse(log.note(WorkLog.Kind.PLANNED, "first"))
        assertTrue(log.note(WorkLog.Kind.LOOKING, "first"))
        assertTrue(log.note(WorkLog.Kind.LOOKING, "first"))
    }

    @Test fun aLongWorkKeepsItsPlanAndForgetsOnlyPassingSteps() {
        val log = log()
        repeat(20) { log.note(WorkLog.Kind.PLANNED, "goal $it") }
        repeat(600) { log.note(WorkLog.Kind.READING, "page $it") }
        val events = log.state().events
        assertEquals(20, events.count { it.kind == WorkLog.Kind.PLANNED })
        assertEquals("page 599", events.last().key)
        assertEquals(400, events.size)
    }

    @Test fun anOrderThatCannotBeKeptOrComesTooLateIsNotTaken() {
        val log = log()
        log.close()
        assertFalse(log.order(WorkLog.Wish.FINISH))
        log.reopen()
        assertTrue(log.order(WorkLog.Wish.FINISH))
        val blocked = WorkLog(File(folder.newFile("plain"), "inside"))
        assertFalse(blocked.order(WorkLog.Wish.FINISH))
        assertTrue(blocked.state().orders.isEmpty())
        assertTrue("the work itself goes on", blocked.note(WorkLog.Kind.STARTED, "start"))
    }

    @Test fun theScreenAndTheWorkShareOneRecordUntilItIsErased() {
        val id = "123e4567-e89b-12d3-a456-426614174000"
        val one = WorkLog.of(folder.root, id)
        assertSame(one, WorkLog.of(folder.root, id))
        one.note(WorkLog.Kind.STARTED, "start")
        WorkLog.erase(folder.root, id)
        assertNotSame(one, WorkLog.of(folder.root, id))
        assertTrue(WorkLog.of(folder.root, id).state().events.isEmpty())
        assertTrue(runCatching { WorkLog.of(folder.root, "../chat_sessions") }.isFailure)
    }

    @Test fun aLongOrderIsKeptToItsLastWord() {
        val words = "كلمة ".repeat(3000) + "النهاية"
        assertTrue(log().order(WorkLog.Wish.CHANGE, words))
        assertEquals(words, log().state().orders.single().words)
    }

    /** GPT, phase 3: what cannot be read is unknown, never "nothing was done". */
    @Test fun aRecordThatCannotBeReadIsNotShownAsNothingDone() {
        val file = File(folder.root, "a")
        file.writeText("{broken")
        val log = log()
        assertTrue(log.state().lost)
        log.note(WorkLog.Kind.PLANNED, "first")
        assertTrue("also after the next start", log().state().lost)
        assertTrue("could not be read" in ProgressWords.message(
            "x", log.state().copy(said = WorkLog.Said(1, "s")), 200))
        assertFalse(log("new").state().lost)
    }

    /** Dot D7-10: what could not be written down is not shown as kept. */
    @Test fun aRecordThatCannotBeWrittenIsSaid() {
        val blocked = WorkLog(File(folder.newFile("not-a-folder"), "a")) { time }
        blocked.note(WorkLog.Kind.STARTED, "start", "Shipping prices")
        assertTrue(blocked.state().unkept)
        val line = org.ecangi.agent.cleanv2.tr(
            "لم أستطع حفظ سجل هذا العمل على الهاتف، فقد لا يبقى ما وصلتُ إليه إن أُغلق Eagle.")
        assertTrue(line in ProgressWords.message("t", blocked.state(), time))
        val good = log("b"); good.note(WorkLog.Kind.STARTED, "start", "x")
        assertFalse(good.state().unkept)
        assertFalse(line in ProgressWords.message("t", good.state(), time))
    }
}
