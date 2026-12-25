package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.DAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.TODAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.row
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CommitmentTellingTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var phone: FakeCommitmentPorts

    @Before fun start() { phone = FakeCommitmentPorts(folder.root) }
    private fun round() = runBlocking { phone.engine().round() }

    /** As PI-FENCE-01 of the predictive review: his Done comes at the last moment before the reminder. */
    @Test fun whatHeFinishedJustBeforeTheReminderIsNotInItAndTheRestStillIs() {
        phone.register.merge(listOf(row("a1", due = TODAY), row("b2", due = TODAY)))
        var finished = false
        phone.whenChecked = { check ->
            if (check == 2 && !finished) finished = phone.register.setStatus("a1", PromiseStatus.DONE)
        }
        round()
        assertTrue(finished)
        assertEquals(listOf(listOf("b2")), phone.alerts.map { notices -> notices.map { it.row.id } })
        assertEquals("the briefing is still given, once", 1, phone.briefings.size)
        assertEquals(PromiseStatus.DONE, phone.register.load().single { it.id == "a1" }.status)
    }

    @Test fun aRegisterThatNeverRestsIsLeftToTheNextRound() {
        phone.register.merge(listOf(row("a1", due = TODAY)))
        var on = true
        var changes = 0
        phone.whenChecked = { check ->
            if (check == 2 && on) phone.register.merge(listOf(row("n${++changes}")))
        }
        round()
        assertEquals("it tried again, but not without end", 3, changes)
        assertEquals(changes + 1, phone.register.load().size)
        assertTrue(phone.alerts.isEmpty())
        on = false
        phone.clock += DAY / 24
        round()
        assertTrue("nothing is lost", phone.alerts.flatten().any { it.row.id == "a1" })
    }
}
