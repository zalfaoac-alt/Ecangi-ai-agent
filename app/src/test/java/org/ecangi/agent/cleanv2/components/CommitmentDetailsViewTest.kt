package org.ecangi.agent.cleanv2.components

import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.promises.CommitmentChannel
import org.ecangi.agent.iaaa.promises.CommitmentLabels
import org.ecangi.agent.iaaa.promises.CommitmentOrigin
import org.ecangi.agent.iaaa.promises.CommitmentOwner
import org.ecangi.agent.iaaa.promises.CommitmentTrack
import org.ecangi.agent.iaaa.promises.PromiseKind
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.PromiseStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate

class CommitmentDetailsViewTest {
    @get:Rule val folder = TemporaryFolder()

    private fun row(channel: CommitmentChannel?, uri: String = "") = PromiseRecord("id", PromiseKind.OWED_BY_OWNER,
        "Dana", "dana@example.test", "x", null, "thread_1", "message_1", "x", 1,
        track = channel?.let { CommitmentTrack(origin = CommitmentOrigin(it, "Offer", uri)) })

    @Test fun everyDecisionCanBeTakenOnTheCard() {
        val buttons = setOf(CommitmentOwner.Action.DONE, CommitmentOwner.Action.NOT_A_COMMITMENT,
            CommitmentOwner.Action.ACCEPT_SUGGESTION, CommitmentOwner.Action.REJECT_SUGGESTION)
        // Closed ones leave the list; they are reopened by telling Eagle in the chat.
        val offered = CommitmentLabels.menu.map { it.first }.toSet() + buttons + CommitmentOwner.Action.REOPEN
        assertEquals(CommitmentOwner.Action.entries.toSet(), offered)
    }

    @Test fun theOriginalOpensWhereItReallyIs() {
        val mail = "https://mail.google.com/mail/#all/thread_1"
        assertEquals(mail, PromisesPresentation.sourceUrl(row(null)))
        assertEquals(mail, PromisesPresentation.sourceUrl(row(CommitmentChannel.GMAIL)))
        assertEquals("content://docs/1",
            PromisesPresentation.sourceUrl(row(CommitmentChannel.FILE, "content://docs/1")))
        assertNull(PromisesPresentation.sourceUrl(row(CommitmentChannel.FILE, "https://evil.example")))
        assertNull(PromisesPresentation.sourceUrl(row(CommitmentChannel.CHAT)))
    }

    @Test fun mailFilesAndChatsStandInOneListByDate() {
        val file = row(CommitmentChannel.FILE).copy(id = "file", sourceAccount = "f", due = LocalDate.of(2027, 1, 2))
        val mail = row(null).copy(id = "mail", sourceAccount = "m", due = LocalDate.of(2027, 1, 1))
        val everything = PromisesPresentation.EVERYTHING
        assertEquals(listOf("mail", "file"),
            PromisesPresentation.open(listOf(file, mail), PromiseKind.OWED_BY_OWNER, everything).map { it.id })
        assertEquals(listOf("file"),
            PromisesPresentation.open(listOf(file, mail), PromiseKind.OWED_BY_OWNER, "f").map { it.id })
    }

    @Test fun everythingIsOfferedFirstOnlyWhenSomethingCameFromOutsideMail() = runBlocking {
        fun state() = PromisesScreenState(mutableStateOf(intArrayOf(0, -1)), mutableStateOf(null), mutableStateOf(null))
        val store = PromiseStore(folder.root)
        store.merge(listOf(row(null)))
        val mailOnly = state().apply { refresh(store) }
        assertEquals("", mailOnly.visibleScope())
        val account = "f".repeat(64)
        store.merge(listOf(row(CommitmentChannel.FILE).copy(id = "file", sourceThreadId = "thread_2",
            sourceMessageId = "message_2", sourceAccount = account)))
        val mixed = state().apply { refresh(store) }
        assertEquals(PromisesPresentation.EVERYTHING, mixed.visibleScope())
        mixed.select(account)
        assertEquals(account, mixed.visibleScope())
    }
}
