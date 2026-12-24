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

    private fun answer(change: String, quote: String, more: String = "") =
        """{"changes":[{"id":"a1","change":"$change","sourceId":"message_later","quote":"$quote",
            "certainty":"clear"$more}]}"""

    @Test fun auditJ_anOldMessageReadLateNeverUndoesWhatCameAfterIt() {
        val moved = CommitmentLifecycle.apply(row("a1", due = TODAY.plusDays(1)), CommitmentLifecycle.Move(
            CommitmentStage.RENEGOTIATED, CommitmentActor.EVIDENCE, NOW, CommitmentFixtures.proof(), TODAY.plusDays(9)))
        val old = CommitmentFixtures.mail(moved, "No need for it anymore.", false, NOW - 1000)
        assertEquals(moved, CommitmentReconciler.apply(listOf(moved), old,
            answer("CANCELLED", "No need for it anymore."), true, NOW).single())
        val his = CommitmentOwner.decide(row("a1"), CommitmentOwner.Decision(CommitmentOwner.Action.CONFIRM, NOW))
        val after = CommitmentReconciler.apply(listOf(his), old, answer("CANCELLED", "No need for it anymore."),
            true, NOW).single()
        assertEquals("his later word stands; it is only asked", PromiseStatus.OPEN, after.status)
    }

    @Test fun auditK_aRefusedChangeIsNotOfferedAgain() {
        val open = row("a1")
        val message = CommitmentFixtures.mail(open, "I think it is all done.", true)
        val reply = answer("FULFILLED", "I think it is all done.")
        val offered = CommitmentReconciler.apply(listOf(open), message, reply, true, NOW).single()
        assertEquals(CommitmentStage.FULFILLED, offered.track?.suggestion?.stage)
        val refused = CommitmentOwner.decide(offered,
            CommitmentOwner.Decision(CommitmentOwner.Action.REJECT_SUGGESTION, NOW))
        assertEquals(refused, CommitmentReconciler.apply(listOf(refused), message, reply, true, NOW).single())
    }

    @Test fun auditL_whatCannotBeReadBackIsNeverWritten() {
        val store = PromiseStore(folder.root)
        store.merge(listOf(row("a1")))
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            store.update(PromisePublication.ownerDecision) { it + it.first().copy(id = "b2") }
        }
        assertEquals("a1", store.load().single().id)
    }

    @Test fun auditM_aSentenceCutBetweenTwoPassagesIsWholeInOneOfThem() {
        val sentence = "I promised Karim to send the signed plan on Monday."
        val text = "x".repeat(3980) + " " + sentence + " " + "y".repeat(5000)
        assertTrue(CommitmentFiles.passages(text).any { sentence in it })
        val numbered = (1..4000).joinToString(" ")
        val parts = CommitmentFiles.passages(numbered)
        assertTrue((1..4000).all { number -> parts.any { " $number " in " $it " } })
        assertTrue(numbered.endsWith(parts.last()))
    }

    @Test fun auditN_aCorrectedSideIsNotFoundASecondTimeWhenReadRight() {
        val store = PromiseStore(folder.root)
        store.merge(listOf(row("a1")))
        decide(store, "a1", CommitmentOwner.Action.WRONG_SIDE)
        val right = row("a1").copy(id = "read_right", kind = PromiseKind.OWED_TO_OWNER)
        assertEquals(0, store.merge(listOf(right)))
        assertEquals(1, CommitmentMerge.add(store.load(), listOf(right)).size)
    }

    @Test fun auditO_oneBrokenSourceNeverHidesTheOthers() = runBlocking {
        val phone = FakeCommitmentPorts(folder.root)
        phone.notes = listOf(chat("poison"))
        phone.documents = listOf(chat("I promised Karim the plan.").copy(id = "file", channel = CommitmentChannel.FILE))
        phone.beforeAnswer = { if ("poison" in phone.questions.last()) throw SecurityException("broken source") }
        phone.engine().round()
        val state = phone.states.load()
        assertEquals(SourceOutcome.FAILED, state.reports[CommitmentSource.CHATS]?.outcome)
        assertEquals(SourceOutcome.OK, state.reports[CommitmentSource.FILES]?.outcome)
    }

    @Test fun auditP_acceptingThatAMonthlyOneIsDoneOpensTheNextMonth() {
        val offered = row("a1", due = TODAY).with {
            it.copy(timing = it.timing.copy(repeat = CommitmentRepeat.MONTHLY),
                suggestion = CommitmentSuggestion(CommitmentStage.FULFILLED, CommitmentFixtures.proof(), null))
        }
        val next = CommitmentOwner.decide(offered,
            CommitmentOwner.Decision(CommitmentOwner.Action.ACCEPT_SUGGESTION, NOW))
        assertEquals(PromiseStatus.OPEN, next.status)
        assertEquals(TODAY.plusMonths(1), next.due)
    }

    @Test fun auditQ_aDateReadLaterDoesNotChangeWhoTheRecordIs() {
        val found = row("a1").copy(what = "I will send it by the 30th.", evidenceQuote = "I will send it by the 30th.")
        val read = CommitmentDetails.apply(listOf(found), listOf(found),
            """{"details":[{"id":"a1","due":"2026-12-30","dueWords":"by the 30th"}]}""").single()
        assertEquals(LocalDate.of(2026, 12, 30), read.due)
        assertEquals(PromiseIdentity.dedupeKey(found), PromiseIdentity.dedupeKey(read))
    }

    @Test fun auditR_aDamagedFileIsPassedOver() = runBlocking {
        val home = CommitmentFiles.Entry("content://home", "home", "home", true, 0, 0)
        val inside = listOf("broken.pdf", "good.txt").map {
            CommitmentFiles.Entry("content://$it", it, it, false, 1, 9)
        }
        val tree = object : CommitmentFiles.Tree {
            override fun root(picked: String) = home
            override fun children(picked: String, folder: CommitmentFiles.Entry) = inside
            override fun copy(entry: CommitmentFiles.Entry, target: java.io.File) = true.also { target.writeText("x") }
        }
        val files = CommitmentFiles(tree, { file ->
            check(file.extension != "pdf") { "damaged" }
            "good"
        }, folder.root)
        val read = files.read(CommitmentState(CommitmentSettings(allowedFolders = setOf("home"))), NOW)
        assertEquals(listOf("good.txt"), read.threads.map { it.label })
        assertEquals(SourceOutcome.PARTIAL, read.report.outcome)
    }
}
