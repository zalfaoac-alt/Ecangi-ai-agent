package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.DAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.NOW
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.TODAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.chat
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.mail
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.row
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalTime

/** The acceptance scenario: the owner never opens the commitments and never asks for a review. */
class CommitmentEngineTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var phone: FakeCommitmentPorts

    @Before fun start() { phone = FakeCommitmentPorts(folder.root) }

    private fun round(urgent: Boolean = false) = runBlocking { phone.engine().round(urgent) }
    private fun saved(id: String) = phone.register.load().single { it.id == id }
    private fun later(hours: Long) { phone.clock += hours * DAY / 24 }

    private fun promise(party: String, sentence: String) = JSONArray().put(JSONObject().put("sourceId", "chat-000001")
        .put("side", "OWED_BY_OWNER").put("party", party).put("quote", sentence).put("certainty", "clear"))

    private fun done(id: String, quote: String) = JSONArray().put(JSONObject().put("id", id).put("change", "FULFILLED")
        .put("sourceId", "message_later").put("quote", quote).put("certainty", "clear"))

    @Test fun fromDiscoveryToClosureWithoutOneRequest() {
        phone.notes = listOf(chat("I promised Karim the plan tomorrow."))
        phone.discovery = { promise("Karim", "I promised Karim the plan tomorrow.") }
        round()
        val found = phone.register.load().single()
        assertEquals("Karim", found.counterpartyName)
        assertEquals(TODAY.plusDays(1), found.due)
        assertEquals(CommitmentNotices.Kind.DUE_SOON, phone.alerts.single().single().kind)
        assertEquals("the first briefing of the day", 1, phone.briefings.size)

        later(24)
        round()
        assertEquals(CommitmentNotices.Kind.DUE_TODAY, phone.alerts.last().single().kind)
        later(24)
        round()
        assertEquals(CommitmentStage.OVERDUE, phone.register.load().single().track?.stage)
        assertEquals(CommitmentNotices.Kind.OVERDUE, phone.alerts.last().single().kind)

        phone.notes = listOf(chat("Karim has the plan.", phone.clock, "message_later"))
        phone.discovery = { JSONArray() }
        phone.changes = { done(found.id, "Karim has the plan.") }
        later(2)
        round()
        assertEquals(PromiseStatus.DONE, phone.register.load().single().status)
        val alertsSoFar = phone.alerts.size
        later(24 * 9)
        round()
        assertEquals("a closed one never speaks again", alertsSoFar, phone.alerts.size)
    }

    @Test fun newMailIsComparedAloneAndItsRealTimeIsKept() {
        val bare = row("a1").copy(track = null)
        phone.mailRows = listOf(bare)
        phone.mailbox = listOf(mail(bare, "I will send the a1 list.", true, NOW - 5 * DAY, "message_a1"))
        round()
        assertEquals(NOW - 5 * DAY, saved("a1").track?.origin?.sentAt)
        phone.mailbox = listOf(mail(bare, "Got the list.", false, NOW - DAY))
        phone.changes = { done("a1", "Got the list.") }
        later(1)
        round()
        assertEquals(PromiseStatus.DONE, saved("a1").status)
        val asked = phone.questions.size
        later(1)
        round()
        assertEquals("an unchanged mailbox costs nothing", asked, phone.questions.size)
    }

    @Test fun offlineNothingIsLostAndRemindersGoOn() {
        phone.register.merge(listOf(row("a1", due = TODAY)))
        phone.notes = listOf(chat("I promised Karim the plan."))
        phone.discovery = { promise("Karim", "I promised Karim the plan.") }
        phone.online = false
        round()
        assertEquals(CommitmentNotices.Kind.DUE_TODAY, phone.alerts.single().single().kind)
        assertEquals(SourceOutcome.UNAVAILABLE, phone.states.load().reports[CommitmentSource.GMAIL]?.outcome)
        assertTrue(CommitmentSource.GMAIL in phone.briefings.single().unchecked)
        phone.online = true
        later(1)
        round(urgent = true)
        assertEquals(2, phone.register.load().size)
        assertEquals(SourceOutcome.OK, phone.states.load().reports[CommitmentSource.CHATS]?.outcome)
    }

    @Test fun aModelFailureInTheMiddleIsRepeatedWithoutDuplicates() {
        phone.notes = listOf(chat("I promised Karim the plan."))
        phone.discovery = { promise("Karim", "I promised Karim the plan.") }
        phone.beforeAnswer = { throw java.io.IOException("cut") }
        round()
        assertTrue(phone.register.load().isEmpty())
        assertEquals(SourceOutcome.PARTIAL, phone.states.load().reports[CommitmentSource.CHATS]?.outcome)
        phone.beforeAnswer = {}
        repeat(3) { later(1); round() }
        assertEquals(1, phone.register.load().size)
    }

    @Test fun aBusyMailboxMovesForwardThoughOneRoundCannotReadItAll() {
        val rows = (1..60).map { row("n$it") }
        phone.register.merge(rows)
        phone.mailbox = rows.map { mail(it, "Got ${it.id}.", false, NOW - 1) }
        phone.states.change { it.copy(settings = CommitmentSettings(sources = setOf(CommitmentSource.GMAIL))) }
        round()
        val first = phone.states.load()
        assertEquals(SourceOutcome.PARTIAL, first.reports[CommitmentSource.GMAIL]?.outcome)
        assertTrue(first.threads.size in 1..59)
        later(1)
        round()
        assertEquals(60, phone.states.load().threads.size)
        assertEquals(SourceOutcome.OK, phone.states.load().reports[CommitmentSource.GMAIL]?.outcome)
    }

    @Test fun stopDuringAnAnswerWritesNothing() {
        phone.notes = listOf(chat("I promised Karim the plan."))
        phone.discovery = { promise("Karim", "I promised Karim the plan.") }
        phone.beforeAnswer = { phone.alive = false }
        assertThrows(CancellationException::class.java) { round() }
        assertTrue(phone.register.load().isEmpty())
        assertTrue(phone.alerts.isEmpty() && phone.briefings.isEmpty())
        assertEquals(0, phone.states.load().chatsTo)
    }

    @Test fun hisDecisionTakenWhileTheModelThinksWins() {
        val waiting = row("a1")
        phone.register.merge(listOf(waiting))
        phone.mailbox = listOf(mail(waiting, "Got the list.", false, NOW - 1))
        phone.changes = { done("a1", "Got the list.") }
        phone.beforeAnswer = { phone.register.setStatus("a1", PromiseStatus.DISMISSED) }
        round()
        assertEquals(PromiseStatus.DISMISSED, saved("a1").status)
        assertEquals(CommitmentActor.OWNER, saved("a1").track?.history?.single()?.by)
    }

    @Test fun switchedOffReadsNothingAndEachSourceObeysItsOwnSwitch() {
        phone.notes = listOf(chat("I promised Karim the plan."))
        phone.states.change { it.copy(settings = it.settings.copy(on = false)) }
        round(urgent = true)
        assertTrue(phone.questions.isEmpty() && phone.briefings.isEmpty())
        phone.states.change {
            it.copy(settings = CommitmentSettings(sources = setOf(CommitmentSource.GMAIL)))
        }
        round()
        assertTrue(phone.questions.isEmpty())
        assertEquals(setOf(CommitmentSource.GMAIL), phone.states.load().reports.keys)
    }

    @Test fun hisPacesAreKeptAndARefusedAlertIsTriedAgain() {
        phone.register.merge(listOf(row("a1", due = TODAY)))
        phone.accepted = false
        round()
        assertEquals(0, phone.states.load().lastAlert)
        assertTrue(phone.states.load().briefedOn.isEmpty())
        phone.accepted = true
        later(1)
        round()
        assertEquals(1, phone.alerts.size)
        phone.register.merge(listOf(row("b2", due = TODAY)))
        later(1)
        round()
        assertEquals("twice a day: the next one waits for 6 PM", 1, phone.alerts.size)
        later(6)
        round()
        assertEquals(listOf("b2"), phone.alerts.last().map { it.row.id })
        assertEquals(1, phone.briefings.size)
    }

    @Test fun draftsAndConflictsArePreparedOnceAndNothingIsSent() {
        val hour = { id: String -> row(id, due = TODAY.plusDays(2)).let {
            it.copy(track = it.track?.copy(timing = CommitmentTiming("at 9", LocalTime.of(9, 0))))
        } }
        phone.register.merge(listOf(row("late", PromiseKind.OWED_TO_OWNER, TODAY.minusDays(1)), hour("a1"), hour("b2")))
        round()
        assertEquals("Hello Dana, is there any news?", saved("late").track?.draft)
        assertEquals(CommitmentConflicts.Kind.SAME_HOUR, phone.clashes.single().kind)
        val asked = phone.questions.size
        later(9)
        round()
        assertEquals(1, phone.clashes.size)
        assertEquals(asked, phone.questions.size)
    }

    @Test fun anOpenedBusinessConversationIsReadAtOnce() = runBlocking {
        phone.discovery = { promise("Karim", "I promised Karim the plan.") }
        phone.engine().read(chat("I promised Karim the plan."))
        assertEquals(1, phone.register.load().size)
        phone.states.change { it.copy(settings = it.settings.copy(on = false)) }
        val asked = phone.questions.size
        phone.engine().read(chat("Another one."))
        assertEquals(asked, phone.questions.size)
    }

    @Test fun manyArrivalsDoNotMeanManySearches() {
        round()
        val first = phone.states.load().lastSearch
        phone.clock += 60_000
        round(urgent = true)
        assertEquals(first, phone.states.load().lastSearch)
        phone.clock += 900_000
        round(urgent = true)
        assertEquals(phone.clock, phone.states.load().lastSearch)
        assertFalse(phone.questions.any { "PREFERENCES" in it })
    }
}
