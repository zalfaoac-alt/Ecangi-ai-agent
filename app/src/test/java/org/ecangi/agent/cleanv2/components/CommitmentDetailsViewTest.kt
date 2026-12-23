package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.promises.CommitmentChannel
import org.ecangi.agent.iaaa.promises.CommitmentLabels
import org.ecangi.agent.iaaa.promises.CommitmentOrigin
import org.ecangi.agent.iaaa.promises.CommitmentOwner
import org.ecangi.agent.iaaa.promises.CommitmentTrack
import org.ecangi.agent.iaaa.promises.PromiseKind
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CommitmentDetailsViewTest {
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
}
