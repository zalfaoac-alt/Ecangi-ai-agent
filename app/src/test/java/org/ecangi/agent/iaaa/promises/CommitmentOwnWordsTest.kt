package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.DAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.NOW
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.chat
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.proof
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.row
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.with
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** At the budget a free service reads his chats: no sentence of his mail, files or WhatsApp is in what it gets. */
class CommitmentOwnWordsTest {
    @get:Rule val folder = TemporaryFolder()
    private val phone by lazy { FakeCommitmentPorts(folder.root) }

    private fun from(channel: CommitmentChannel, name: String, detailed: Boolean) = row(name).with {
        it.copy(origin = it.origin.copy(channel = channel), detailed = detailed) }
    private fun changedByMail() = from(CommitmentChannel.CHAT, "moved", true).with {
        it.copy(history = listOf(CommitmentChange(1, NOW - DAY / 2, CommitmentStage.RENEGOTIATED,
            CommitmentActor.EVIDENCE, proof()))) }
    private val foreign = listOf("mail", "file", "whatsapp", "moved").map { "the $it list" }
    private fun round() = runBlocking { phone.engine().round(false) }

    private fun everySource(detailed: Boolean) {
        phone.register.merge(listOf(from(CommitmentChannel.GMAIL, "mail", detailed),
            from(CommitmentChannel.FILE, "file", detailed), from(CommitmentChannel.WHATSAPP, "whatsapp", detailed),
            from(CommitmentChannel.CHAT, "chat", detailed), changedByMail()))
        phone.notes = listOf(chat("I sent Dana everything."))
    }

    private fun nothingForeign() = phone.seenFree.forEach { question ->
        (foreign + FakeCommitmentPorts.LESSON).forEach { assertFalse("$it in\n$question", it in question) } }

    @Test fun onlyWhatHeWroteHimselfIsInAQuestionAFreeServiceMayAnswer() {
        everySource(detailed = false)
        phone.free = true
        round()
        val seen = phone.seenFree.toList()
        assertTrue("his note is read", seen.any { "\"commitments\"" in it && "I sent Dana everything." in it })
        assertTrue("and compared with his own", seen.any { "\"changes\"" in it && "the chat list" in it })
        assertTrue("and its details are read", seen.any { "\"details\"" in it && "the chat list" in it })
        nothingForeign()
    }

    @Test fun theOthersWaitForHisServiceAndAreComparedThenWithoutASecondSearch() {
        everySource(detailed = true)
        phone.free = true
        round()
        assertEquals(NOW - 1, phone.states.load().chatsOwed)
        phone.free = false
        phone.questions.clear()
        phone.clock += DAY
        round()
        val compared = phone.questions.single { "\"changes\"" in it }
        (foreign + "the chat list").forEach { assertTrue(it, it in compared) }
        assertTrue("not searched again", phone.questions.none { "\"commitments\"" in it })
        assertEquals(0L, phone.states.load().chatsOwed)
        phone.questions.clear()
        phone.clock += DAY
        round()
        assertTrue("and only once", phone.questions.isEmpty())
    }

    @Test fun aBudgetThatEndsWithAQuestionSendsOnlyTheReducedOne() {
        everySource(detailed = true)
        val ports = object : CommitmentPorts by phone {
            override suspend fun model(prompt: String, ownWords: Boolean): String {
                if (!ownWords) phone.free = true
                return phone.model(prompt, ownWords)
            }
        }
        runBlocking { CommitmentEngine(CommitmentWork(phone.register, phone.states, ports,
            PromisePublication.Permit { checkpoint, replace -> checkpoint(); replace() }) { true }).round(false) }
        assertTrue(phone.seenFree.any { "the chat list" in it })
        nothingForeign()
        assertEquals("the note was understood", SourceOutcome.OK,
            phone.states.load().reports.getValue(CommitmentSource.CHATS).outcome)
    }

    @Test fun aDraftForSomebodyIsWrittenFromHisOwnChatOnly() {
        val late = NOW - 30 * DAY
        phone.register.merge(listOf(CommitmentChannel.GMAIL to "mail", CommitmentChannel.CHAT to "chat").map { (c, n) ->
            row(n, PromiseKind.OWED_TO_OWNER, CommitmentFixtures.TODAY.minusDays(9)).with {
                it.copy(origin = it.origin.copy(channel = c, sentAt = late)) } })
        phone.free = true
        phone.discovery = { JSONArray() }
        round()
        assertTrue(phone.seenFree.any { "theyPromised" in it && "the chat list" in it })
        nothingForeign()
    }

    @Test fun aDeeperPastIsSearchedAlsoAfterAStretchWithAFreeService() {
        val sessions = listOf(ChatSession("s", "T", listOf(
            ChatMessage("user", "OLD NOTE I promised Karim the plan", NOW - 50 * DAY),
            ChatMessage("user", "NEW NOTE hello", NOW - 1000)), NOW))
        val ports = object : CommitmentPorts by phone {
            override suspend fun chats(state: CommitmentState) = CommitmentChats.read(sessions, state, phone.clock)
        }
        fun day() = runBlocking {
            CommitmentEngine(CommitmentWork(phone.register, phone.states, ports,
                PromisePublication.Permit { checkpoint, replace -> checkpoint(); replace() }) { true }).round(false)
            phone.clock += DAY
        }
        phone.register.merge(listOf(from(CommitmentChannel.GMAIL, "mail", true)))
        phone.states.change { it.copy(settings = it.settings.copy(backfillDays = 7)) }
        phone.free = true
        day()
        phone.free = false
        day()
        phone.questions.clear()
        phone.states.change { it.copy(settings = it.settings.copy(backfillDays = 90)) }
        day()
        assertTrue(phone.questions.any { "\"commitments\"" in it && "OLD NOTE" in it })
    }

    @Test fun aFullHistoryNoLongerProvesWhereAllOfItCameFrom() {
        val change = CommitmentChange(1, NOW, CommitmentStage.RENEGOTIATED, CommitmentActor.OWNER)
        fun changed(times: Int) = from(CommitmentChannel.CHAT, "chat", true).with {
            it.copy(history = List(times) { change }) }
        assertTrue(CommitmentOwnWords.of(changed(CommitmentLifecycle.MAX_HISTORY - 1)))
        assertFalse(CommitmentOwnWords.of(changed(CommitmentLifecycle.MAX_HISTORY)))
    }
}
