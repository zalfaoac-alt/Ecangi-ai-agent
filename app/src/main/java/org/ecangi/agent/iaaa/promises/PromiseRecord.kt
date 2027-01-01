package org.ecangi.agent.iaaa.promises

import java.time.LocalDate

enum class PromiseKind { OWED_BY_OWNER, OWED_TO_OWNER }
enum class PromiseStatus { OPEN, DONE, DISMISSED }

internal data class ReviewedPromiseSource(val threadId: String, val messageId: String)

data class PromiseRecord(
    val id: String,
    val kind: PromiseKind,
    val counterpartyName: String,
    val counterpartyAddress: String,
    val what: String,
    val due: LocalDate?,
    val sourceThreadId: String,
    val sourceMessageId: String,
    val evidenceQuote: String,
    val createdAt: Long,
    val status: PromiseStatus = PromiseStatus.OPEN,
    /** Opaque namespace of a confirmed connected mailbox; null for unverified legacy rows. */
    val sourceAccount: String? = null,
    val needsReview: Boolean = false,
    /** Manually attempted Beirut minute -> verified schedule id (empty if unconfirmed). */
    val reminderHistory: Map<String, String> = emptyMap(),
    /** Source-grounded relative date used for identity, independently of a model-supplied display date. */
    val evidenceDate: LocalDate? = null,
    /** Lifecycle, evidence history and follow-up state; null until the engine first looks at an older row. */
    val track: CommitmentTrack? = null
)
