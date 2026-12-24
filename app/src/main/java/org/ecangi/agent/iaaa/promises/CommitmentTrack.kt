package org.ecangi.agent.iaaa.promises

import java.time.LocalDate
import java.time.LocalTime

/** Where one commitment stands. A stage never says more than its latest recorded evidence supports. */
enum class CommitmentStage {
    PROPOSED, CONFIRMED, CONDITIONAL, ACTIVE, WAITING, PARTIAL, FULFILLED, OVERDUE, RENEGOTIATED, CANCELLED,
    DISPUTED, DISMISSED;

    /** Finished: only the owner can reopen it. */
    val closed: Boolean get() = this == FULFILLED || this == CANCELLED || this == DISMISSED
}

enum class CommitmentChannel { GMAIL, CHAT, WHATSAPP, FILE }

/** How well the record is supported. There is no invented percentage; [CONFIRMED] is the owner's word only. */
enum class CommitmentGrounding { CONFIRMED, PROBABLE, AMBIGUOUS }

enum class CommitmentActor { OWNER, EVIDENCE, ENGINE }
enum class CommitmentImportance { HIGH, NORMAL, LOW }
enum class CommitmentRepeat { NONE, DAILY, WEEKLY, MONTHLY }

/** What supports a change: the message it came from and its exact words. */
data class CommitmentProof(
    val channel: CommitmentChannel, val threadId: String, val messageId: String, val quote: String, val at: Long
)

data class CommitmentChange(
    val version: Int, val at: Long, val stage: CommitmentStage, val by: CommitmentActor,
    val proof: CommitmentProof? = null, val due: LocalDate? = null
)

/** A change found in later messages that the evidence alone does not settle: shown to the owner, never applied. */
data class CommitmentSuggestion(val stage: CommitmentStage, val proof: CommitmentProof, val due: LocalDate?)

/** When it is due, beyond the date itself. [words] are the exact words of the source that name the time. */
data class CommitmentTiming(
    val words: String = "", val time: LocalTime? = null, val from: LocalDate? = null,
    val repeat: CommitmentRepeat = CommitmentRepeat.NONE, val verified: Boolean = false,
    /** The day of the month a monthly commitment really means, so 31 January is not turned into the 28th forever. */
    val day: Int = 0
)

/** What the source said before the date moved or the side was corrected. The identity of the record rests on it. */
data class CommitmentFound(val kind: PromiseKind, val due: LocalDate?)

/** The source as the owner knows it: a chat title or a file name, and for a file where to open it. */
data class CommitmentOrigin(
    val channel: CommitmentChannel = CommitmentChannel.GMAIL, val label: String = "", val uri: String = "",
    val sentAt: Long = 0
)

/** The living part of a commitment, kept inside its one record in the promises register. */
data class CommitmentTrack(
    val version: Int = 1,
    val stage: CommitmentStage = CommitmentStage.PROPOSED,
    val grounding: CommitmentGrounding = CommitmentGrounding.AMBIGUOUS,
    val importance: CommitmentImportance = CommitmentImportance.NORMAL,
    val origin: CommitmentOrigin = CommitmentOrigin(),
    val timing: CommitmentTiming = CommitmentTiming(),
    val condition: String = "",
    val needs: Set<String> = emptySet(),
    val history: List<CommitmentChange> = emptyList(),
    val suggestion: CommitmentSuggestion? = null,
    val snoozedUntil: Long = 0,
    val postponed: Int = 0,
    /** Alerts already delivered, by kind and due date: the same one is never sent twice, even after a restore. */
    val alerts: Map<String, Long> = emptyMap(),
    val draft: String = "",
    /** The details were already read from the source; the model is not asked again. */
    val detailed: Boolean = false,
    /** Set at the first change of date or side; until then the record itself still says what was found. */
    val found: CommitmentFound? = null,
    /** Changes the owner refused, by message and stage: the same message never proposes the same one again. */
    val refused: Set<String> = emptySet()
)
