package org.ecangi.agent.iaaa.promises

import java.time.LocalDate
import java.time.LocalDateTime

/** Synthetic people and sentences only. "Now" is Thursday 24 December 2026, 10:00 AM in Beirut. */
internal object CommitmentFixtures {
    val NOW = at("2026-12-24T10:00")
    const val DAY = 86_400_000L
    val MAIL: String = CommitmentReader.digest("gmail:fixture")
    val TODAY: LocalDate = LocalDate.of(2026, 12, 24)

    fun at(local: String): Long =
        LocalDateTime.parse(local).atZone(PromiseDueDate.beirut).toInstant().toEpochMilli()

    fun row(
        id: String, kind: PromiseKind = PromiseKind.OWED_BY_OWNER, due: LocalDate? = null,
        track: CommitmentTrack = tracked(kind)
    ) = PromiseRecord(id = id, kind = kind, counterpartyName = "Dana", counterpartyAddress = "dana@example.test",
        what = "I will send the $id list.", due = due, sourceThreadId = "thread_$id", sourceMessageId = "message_$id",
        evidenceQuote = "I will send the $id list.", createdAt = NOW - DAY, sourceAccount = MAIL,
        evidenceDate = due, track = track)

    fun tracked(kind: PromiseKind = PromiseKind.OWED_BY_OWNER, sentAt: Long = NOW - DAY) = CommitmentTrack(
        stage = CommitmentLifecycle.running(kind), grounding = CommitmentGrounding.PROBABLE,
        origin = CommitmentOrigin(sentAt = sentAt), timing = CommitmentTiming(verified = true), detailed = true)

    fun PromiseRecord.with(change: (CommitmentTrack) -> CommitmentTrack): PromiseRecord =
        copy(track = change(CommitmentLifecycle.trackOf(this)))

    fun mail(row: PromiseRecord, body: String, mine: Boolean?, at: Long = NOW, id: String = "message_later") =
        SourceThread(CommitmentChannel.GMAIL, row.sourceThreadId, MAIL, "", "",
            listOf(SourceText(id, at, mine, body)), row.counterpartyAddress)

    fun chat(body: String, at: Long = NOW, id: String = "chat-000001") = SourceThread(CommitmentChannel.CHAT,
        "session-1", CommitmentChats.ACCOUNT, "Work", "", listOf(SourceText(id, at, true, body)))

    fun proof(quote: String = "Received, thank you.") =
        CommitmentProof(CommitmentChannel.GMAIL, "thread_a1", "message_b2", quote, NOW)
}
