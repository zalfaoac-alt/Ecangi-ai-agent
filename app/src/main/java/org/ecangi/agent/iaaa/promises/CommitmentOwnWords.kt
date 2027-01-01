package org.ecangi.agent.iaaa.promises

/**
 * At his budget a free service reads his own chats only. Mail, files and WhatsApp were approved for one service, so
 * nothing taken from them, not even one sentence of a commitment found there, is in a question a free one may answer.
 */
internal object CommitmentOwnWords {
    /** Everything known about [row] comes from his own chats: where it was found and what changed it since. */
    fun of(row: PromiseRecord): Boolean {
        val track = CommitmentLifecycle.trackOf(row)
        // A full history has lost some of its changes, and with them what they came from.
        return track.origin.channel == CommitmentChannel.CHAT && track.history.size < CommitmentLifecycle.MAX_HISTORY &&
            track.history.all { it.proof == null || it.proof.channel == CommitmentChannel.CHAT }
    }

    /** These notes were compared with the commitments of his chats only; the others still wait for them. */
    fun later(state: CommitmentState, thread: SourceThread): CommitmentState {
        val before = thread.texts.minOf { it.at } - 1
        return state.copy(chatsOwed = if (state.chatsOwed == 0L) before else minOf(state.chatsOwed, before))
    }

    /** His approved service works again: those notes are read once more, and only compared. */
    fun again(state: CommitmentState): CommitmentState = if (state.chatsOwed == 0L) state
        else state.copy(chatsTo = minOf(state.chatsTo, state.chatsOwed), chatsOwed = 0, chatsRead = emptyMap(),
            chatsKnown = maxOf(state.chatsKnown, state.chatsTo), tries = emptyMap())
}
