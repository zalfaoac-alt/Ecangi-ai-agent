package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.DAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.NOW
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.TODAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.chat
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.row
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.with
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate

/** Findings of the independent audit of 24 December 2026. Each test failed on the code as it was before. */
class CommitmentAuditTest {
    @get:Rule val folder = TemporaryFolder()

    private fun decide(store: PromiseStore, id: String, action: CommitmentOwner.Action, due: LocalDate? = null) =
        store.update(PromisePublication.ownerDecision) { rows ->
            rows.map { if (it.id == id) CommitmentOwner.decide(it, CommitmentOwner.Decision(action, NOW, due)) else it }
        }

    @Test fun auditA_aMovedDateNeverMakesTheWholeRegisterUnreadable() {
        val store = PromiseStore(folder.root)
        val first = row("a1", due = TODAY.plusDays(1))
        val second = first.copy(id = "b2", sourceMessageId = "message_b2", due = TODAY.plusDays(8),
            evidenceDate = TODAY.plusDays(8))
        store.merge(listOf(first, second))
        decide(store, "a1", CommitmentOwner.Action.NEW_DATE, TODAY.plusDays(8))
        assertEquals(setOf("a1", "b2"), PromiseStore(folder.root).load().map { it.id }.toSet())
    }

    @Test fun auditB_aTurnedSideSurvivesTheNextReadingOfTheSameMail() {
        val store = PromiseStore(folder.root)
        val found = row("a1")
        store.merge(listOf(found))
        decide(store, "a1", CommitmentOwner.Action.WRONG_SIDE)
        assertEquals("the same sentence is not a second commitment", 0, store.merge(listOf(found.copy(track = null))))
        assertEquals(PromiseKind.OWED_TO_OWNER, store.load().single().kind)
    }

    @Test fun auditC_aThirdPersonInTheConversationCannotCloseIt() {
        val mine = row("a1")
        val messages = listOf(PromiseExtraction.Message("message_later", PromiseKind.OWED_TO_OWNER, "Stranger",
            "stranger@example.test", "Got the list.", sentAt = java.time.Instant.ofEpochMilli(NOW)))
        val read = runBlocking {
            CommitmentMail { sweep ->
                sweep.seen(mine.sourceThreadId, messages)
                CommitmentMail.Found(mine.sourceAccount, 0, whole = true, partial = false)
            }.read(CommitmentState(), listOf("box"), NOW)
        }
        val answer = """{"changes":[{"id":"a1","change":"FULFILLED","sourceId":"message_later",
            "quote":"Got the list.","certainty":"clear"}]}"""
        val after = CommitmentReconciler.apply(listOf(mine), read.threads.first(), answer, true, NOW).single()
        assertEquals(PromiseStatus.OPEN, after.status)
        assertEquals(CommitmentStage.FULFILLED, after.track?.suggestion?.stage)
    }

    @Test fun auditD_oneUnreadableChatNeverBlocksTheOnesAfterIt() = runBlocking {
        val phone = FakeCommitmentPorts(folder.root)
        phone.notes = listOf(chat("poison"))
        phone.discovery = { prompt ->
            require("poison" !in prompt) { "the model never answers this one in the right shape" }
            JSONArray().put(JSONObject().put("sourceId", "chat-000002").put("side", "OWED_BY_OWNER")
                .put("party", "Karim").put("quote", "I promised Karim the plan.").put("certainty", "clear"))
        }
        repeat(6) { phone.engine().round(); phone.clock += DAY / 24 }
        val asked = phone.questions.count { "poison" in it }
        assertTrue("asked $asked times", asked in 1..4)
        phone.notes = listOf(chat("I promised Karim the plan.", phone.clock, "chat-000002"))
        phone.clock += DAY / 24
        phone.engine().round()
        assertEquals("Karim", phone.register.load().single().counterpartyName)
    }

    @Test fun auditE_aConversationThatCouldNotBeReadIsTriedAgain() = runBlocking {
        val asked = mutableListOf<String>()
        val mail = CommitmentMail { sweep ->
            asked += sweep.terms
            CommitmentMail.Found(CommitmentFixtures.MAIL, 0, whole = true, partial = asked.size == 1)
        }
        val first = mail.read(CommitmentState(), listOf("box"), NOW)
        var state = first.state
        repeat(4) { state = mail.read(state, listOf("box"), NOW + it * 1000).state }
        assertTrue("the stretch that was read in part is searched again", asked.count { it == asked.first() } >= 2)
    }

    @Test fun auditF_theLastDayOfTheMonthStaysTheLastDay() {
        val monthly = row("a1", due = LocalDate.of(2027, 1, 31)).with {
            it.copy(timing = it.timing.copy(repeat = CommitmentRepeat.MONTHLY))
        }
        assertEquals(LocalDate.of(2027, 3, 31), CommitmentLifecycle.nextRound(monthly, LocalDate.of(2027, 3, 1)))
    }

    @Test fun auditG_aLongFileIsNotCalledFullyChecked() = runBlocking {
        val long = CommitmentFiles.Entry("content://long.txt", "long.txt", "long.txt", false, 1, 90_000)
        val home = CommitmentFiles.Entry("content://home", "home", "home", true, 0, 0)
        val tree = object : CommitmentFiles.Tree {
            override fun root(picked: String) = home
            override fun children(picked: String, folder: CommitmentFiles.Entry) = listOf(long)
            override fun copy(entry: CommitmentFiles.Entry, target: java.io.File) = true.also { target.writeText("x") }
        }
        val files = CommitmentFiles(tree, { "word ".repeat(18_000) }, folder.root)
        var state = CommitmentState(CommitmentSettings(allowedFolders = setOf("home")))
        repeat(2) {
            val read = files.read(state, NOW)
            assertEquals(SourceOutcome.PARTIAL, read.report.outcome)
            state = read.state
        }
    }

    @Test fun auditH_aQuietDayWithWhatsAppInPartSendsNoBriefing() {
        val state = CommitmentState().report(CommitmentSource.WHATSAPP, SourceOutcome.PARTIAL, NOW)
        assertTrue(CommitmentBriefing.of(emptyList(), emptyList(), state, NOW).empty)
    }

    @Test fun auditI_aDeeperFirstSearchChosenLaterIsReallyMade() = runBlocking {
        val mail = CommitmentMail { CommitmentMail.Found(CommitmentFixtures.MAIL, 0, whole = true, partial = false) }
        var state = CommitmentState(CommitmentSettings(backfillDays = 7))
        state = mail.read(state, listOf("box"), NOW).state
        val deeper = state.copy(settings = state.settings.copy(backfillDays = 90))
        val waiting = mail.read(deeper, listOf("box"), NOW + 1000).state.mail.values.single().waiting
        assertTrue(waiting.isNotEmpty() && waiting.minOf { it.from } <= NOW - 89 * DAY)
    }
}
