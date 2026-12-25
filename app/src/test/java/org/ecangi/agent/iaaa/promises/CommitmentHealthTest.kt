package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.DAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.NOW
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.TODAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.chat
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.proof
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.row
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.with
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CommitmentHealthTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun contradictionsAreRepairedAndNothingIsReopened() {
        val done = row("a1").copy(status = PromiseStatus.DONE)
        val shut = row("b2").with { it.copy(stage = CommitmentStage.CANCELLED) }
        val lost = row("c3").with { it.copy(needs = setOf("gone", "a1", "c3")) }
        val asked = row("d4").copy(status = PromiseStatus.DISMISSED).with {
            it.copy(stage = CommitmentStage.DISMISSED,
                suggestion = CommitmentSuggestion(CommitmentStage.FULFILLED, proof(), null))
        }
        val right = CommitmentHealth.repair(listOf(done, shut, lost, asked, row("e5")))
        assertEquals(CommitmentStage.FULFILLED, right[0].track?.stage)
        assertEquals(PromiseStatus.DISMISSED, right[1].status)
        assertEquals(setOf("a1"), right[2].track?.needs)
        assertEquals(null, right[3].track?.suggestion)
        assertEquals(row("e5"), right[4])
        assertEquals("repairing twice changes nothing more", right, CommitmentHealth.repair(right))
    }

    @Test fun aClockThatWasAheadIsPutRight() {
        val ahead = CommitmentState(chatsTo = NOW + 9 * DAY, lastSearch = NOW + DAY, lastAlert = NOW - 1)
        val right = CommitmentHealth.repair(ahead, NOW)
        assertEquals(listOf(NOW - 7 * DAY, NOW, NOW - 1), listOf(right.chatsTo, right.lastSearch, right.lastAlert))
    }

    @Test fun aBrokenSearchNeverSilencesTheRemindersAndIsReported() = runBlocking {
        val phone = FakeCommitmentPorts(folder.root)
        phone.register.merge(listOf(row("a1", due = TODAY)))
        phone.notes = listOf(chat("Hello"))
        phone.beforeAnswer = { throw SecurityException("a source broke in a way nobody expected") }
        phone.engine().round()
        assertEquals(CommitmentNotices.Kind.DUE_TODAY, phone.alerts.single().single().kind)
        assertEquals(setOf(CommitmentHealth.Problem.SEARCH_FAILED), phone.states.load().health.problems)
        phone.clock += DAY / 24
        phone.engine().round()
        assertEquals("told once a day", 1, phone.troubles.size)
        phone.beforeAnswer = {}
        phone.clock += DAY / 24
        phone.engine().round()
        assertTrue("it healed by itself", phone.states.load().health.problems.isEmpty())
    }

    @Test fun anUnreadableRegisterIsToldAndLeftAsItIs() = runBlocking {
        val phone = FakeCommitmentPorts(folder.root)
        val file = File(folder.root, PromiseStore.FILE_NAME).apply { writeText("not a register") }
        phone.engine().round()
        assertEquals(setOf(CommitmentHealth.Problem.REGISTER_UNREADABLE), phone.troubles.single())
        assertEquals("not a register", file.readText())
    }

    @Test fun alertsThatAndroidHidesAreNoticed() = runBlocking {
        val phone = FakeCommitmentPorts(folder.root)
        phone.register.merge(listOf(row("a1", due = TODAY)))
        phone.accepted = false
        phone.engine().round()
        assertTrue(CommitmentHealth.Problem.NOT_SHOWN in phone.states.load().health.problems)
    }

    @Test fun theReportSurvivesSaving() {
        val health = CommitmentHealth(NOW, setOf(CommitmentHealth.Problem.TEXT_SKIPPED), 2, 3, "2026-12-24")
        assertEquals(health, CommitmentHealth.decode(JSONObject(CommitmentHealth.encode(health).toString())))
        assertTrue(health.serious.isEmpty())
    }
}
