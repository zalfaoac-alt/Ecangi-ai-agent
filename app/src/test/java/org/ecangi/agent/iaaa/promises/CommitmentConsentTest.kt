package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.TODAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.chat
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.row
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.with
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalTime

/** CM-01 of Dot's audit: what he takes back ends at once, and only that. */
class CommitmentConsentTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var phone: FakeCommitmentPorts

    @Before fun start() { phone = FakeCommitmentPorts(folder.root) }

    private fun choose(change: (CommitmentSettings) -> CommitmentSettings) =
        phone.states.change { it.copy(settings = change(it.settings)) }
    private fun without(vararg sources: CommitmentSource) = choose { it.copy(sources = it.sources - sources.toSet()) }
    private fun again(vararg sources: CommitmentSource) = choose { it.copy(sources = it.sources + sources) }

    private val sentence = "I promised Karim the plan."
    private fun found(id: String) = JSONArray().put(JSONObject().put("sourceId", id).put("side", "OWED_BY_OWNER")
        .put("party", "Karim").put("quote", sentence).put("certainty", "clear"))

    @Test fun offAndOnAgainDoesNotReviveWorkThatBeganBefore() = runBlocking {
        phone.notes = listOf(chat(sentence))
        phone.discovery = { found("chat-000001") }
        phone.beforeAnswer = { without(CommitmentSource.CHATS); again(CommitmentSource.CHATS) }
        phone.engine().round()
        assertTrue(phone.register.load().isEmpty())
        assertEquals("not taken for read", 0, phone.states.load().chatsTo)
        assertNull("nor for broken", phone.states.load().reports[CommitmentSource.CHATS])
        phone.beforeAnswer = {}
        phone.states.change { it.copy(lastSearch = 0) }
        phone.engine().round()
        assertEquals("the next round reads it under the new permission", 1, phone.register.load().size)
    }

    @Test fun anotherChoiceDoesNotDisturbTheSourceBeingRead() = runBlocking {
        phone.notes = listOf(chat(sentence))
        phone.discovery = { found("chat-000001") }
        phone.beforeAnswer = { without(CommitmentSource.GMAIL); choose { it.copy(daysBefore = 3) } }
        phone.engine().round()
        assertEquals(1, phone.register.load().size)
    }

    @Test fun anotherFolderEndsTheReadingOfFiles() = runBlocking {
        phone.documents = listOf(chat(sentence).copy(id = "file", channel = CommitmentChannel.FILE))
        phone.discovery = { found("chat-000001") }
        phone.beforeAnswer = { choose { it.copy(blockedFolders = it.blockedFolders + "new") } }
        phone.engine().round()
        assertTrue(phone.register.load().isEmpty())
        assertTrue(phone.states.load().files.isEmpty())
    }

    @Test fun anOpenedConversationWaitsNoLongerThanItsPermission() = runBlocking {
        val thread = chat(sentence).copy(channel = CommitmentChannel.WHATSAPP, party = "+961")
        val grant = phone.states.grant(CommitmentSource.WHATSAPP)
        without(CommitmentSource.WHATSAPP)
        assertNull(phone.states.grant(CommitmentSource.WHATSAPP))
        again(CommitmentSource.WHATSAPP)
        phone.engine().read(thread, grant)
        assertTrue(phone.questions.isEmpty())
    }

    @Test fun theEngineSwitchedOffEndsTheRound() {
        phone.notes = listOf(chat(sentence))
        phone.beforeAnswer = { choose { it.copy(on = false) } }
        assertTrue(runCatching { runBlocking { phone.engine().round() } }.exceptionOrNull() is CancellationException)
        assertTrue(phone.register.load().isEmpty() && phone.alerts.isEmpty() && phone.briefings.isEmpty())
    }

    /** One round with a meeting at the hour of a commitment; [atLast] runs just before the reminder is shown. */
    private fun roundWithMeeting(atLast: () -> Unit) = runBlocking {
        val hour = LocalTime.of(9, 0)
        phone.register.merge(listOf(row("a1", due = TODAY).with { it.copy(timing = it.timing.copy(time = hour)) }))
        phone.slots = listOf(CalendarSlot("Meeting", TODAY, hour, null))
        phone.whenChecked = { check -> if (check == 2) atLast() }
        phone.engine().round()
        assertEquals("the reminder itself is shown", listOf("a1"), phone.alerts.flatten().map { it.row.id })
    }

    @Test fun aCalendarHeStillAllowsIsSpokenOf() {
        roundWithMeeting {}
        assertEquals(listOf("Meeting"), phone.clashes.map { it.event })
    }

    @Test fun aCalendarTakenBackAtTheLastMomentIsNot() {
        var taken = false
        roundWithMeeting { if (!taken) { taken = true; without(CommitmentSource.CALENDAR) } }
        assertTrue(taken)
        assertTrue(phone.clashes.isEmpty())
        assertTrue(phone.briefings.none { it.conflicts.isNotEmpty() })
    }

    @Test fun aChangeThatChangesNothingEndsNothing() {
        val grant = checkNotNull(phone.states.grant(CommitmentSource.CHATS))
        phone.states.change { it.copy(lastSearch = 5) }
        assertTrue(grant.holds)
        without(CommitmentSource.CHATS)
        assertFalse(grant.holds)
    }
}
