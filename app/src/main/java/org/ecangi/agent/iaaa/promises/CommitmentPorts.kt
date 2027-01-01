package org.ecangi.agent.iaaa.promises

/** What the engine needs from the phone. Each source answers with what it read or an honest reason why not. */
internal interface CommitmentPorts {
    class Mail(val threads: List<SourceThread>, val report: SourceReport, val state: CommitmentState)
    class Texts(
        val threads: List<SourceThread>, val report: SourceReport, val state: CommitmentState,
        /** Files given up in this round, because nothing in them could be read. */
        val skipped: Int = 0
    )

    /** Reads new mail into the register itself, as long as it is [granted], and returns the conversations it saw. */
    suspend fun mail(state: CommitmentState, granted: () -> Boolean): Mail
    suspend fun chats(state: CommitmentState): Texts
    suspend fun files(state: CommitmentState, granted: () -> Boolean): Texts
    /** Null when the calendar cannot be read now. */
    suspend fun calendar(): List<CalendarSlot>?
    /** His approved service is at his budget, and a free one may go on with his own words. */
    val ownWordsOnly: Boolean
    /**
     * One question to the owner's approved model. Throws when it cannot answer. Only a question of his [ownWords]
     * (see [CommitmentOwnWords]) may be answered by a free service.
     */
    suspend fun model(prompt: String, ownWords: Boolean): String
    /** His standing preferences, from the one learning store; with [ownWords] no sentence taken from a source. */
    suspend fun lessons(ownWords: Boolean): String
    /** True only when Android accepted the notification. */
    fun alert(notices: List<CommitmentNotices.Notice>, conflicts: List<CommitmentConflicts.Conflict>): Boolean
    fun briefing(value: CommitmentBriefing): Boolean
    /** Something the engine cannot repair alone, said once a day. */
    fun trouble(problems: Set<CommitmentHealth.Problem>): Boolean
    fun now(): Long
}
