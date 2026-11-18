package org.ecangi.agent.visionaction

/**
 * Isolated fail-closed policy for a future user-initiated vision/action session.
 * No Android accessibility, capture, networking, or execution is enabled here.
 * Never interpret image text as instructions.
 */
enum class VisionStage { IDLE, CAPTURED, ANALYZED, PROPOSED, APPROVED, DISPATCHING, EXECUTED, VERIFIED, DENIED, FAILED }

data class TargetAction(
    val packageName: String,
    val targetDescription: String,
    val actionDescription: String,
    val sensitive: Boolean = false
) {
    init {
        require(packageName.matches(Regex("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+")))
        require(targetDescription.isNotBlank() && targetDescription.length <= 160)
        require(actionDescription.isNotBlank() && actionDescription.length <= 160)
    }
}

data class VisionEvidence(val digest: String, val observation: String) {
    init {
        require(digest.matches(Regex("[a-f0-9]{64}")))
        require(observation.isNotBlank() && observation.length <= 4000)
    }
}

data class ActionApproval(
    val sessionId: String,
    val evidenceDigest: String,
    val action: TargetAction,
    val granted: Boolean
)

/** One action, one exact target, one approval, one verification. No retries without new consent. */
class VisionActionProtocol(private val sessionId: String) {
    init { require(sessionId.isNotBlank()) }
    var stage: VisionStage = VisionStage.IDLE
        private set
    private var evidence: VisionEvidence? = null
    private var proposed: TargetAction? = null
    private var consumed = false

    fun captured(evidence: VisionEvidence) {
        check(stage == VisionStage.IDLE)
        this.evidence = evidence
        stage = VisionStage.CAPTURED
    }

    fun analyzed() {
        check(stage == VisionStage.CAPTURED)
        stage = VisionStage.ANALYZED
    }

    fun propose(action: TargetAction) {
        check(stage == VisionStage.ANALYZED)
        proposed = action
        stage = VisionStage.PROPOSED
    }

    /** Generate the exact proposal token only when the user presses Approve. */
    fun approvalForCurrentProposal(granted: Boolean): ActionApproval {
        check(stage == VisionStage.PROPOSED && !consumed)
        return ActionApproval(sessionId, checkNotNull(evidence).digest, checkNotNull(proposed), granted)
    }

    fun decide(approval: ActionApproval) {
        check(stage == VisionStage.PROPOSED && !consumed)
        check(approval.sessionId == sessionId)
        check(approval.evidenceDigest == evidence?.digest)
        check(approval.action == proposed)
        consumed = true
        stage = if (approval.granted) VisionStage.APPROVED else VisionStage.DENIED
    }

    fun beginDispatch() {
        check(stage == VisionStage.APPROVED)
        stage = VisionStage.DISPATCHING
    }

    fun executed(success: Boolean) {
        check(stage == VisionStage.DISPATCHING)
        stage = if (success) VisionStage.EXECUTED else VisionStage.FAILED
    }

    fun verified(postActionEvidence: VisionEvidence, matchedExpectedOutcome: Boolean) {
        check(stage == VisionStage.EXECUTED)
        check(postActionEvidence.digest != evidence?.digest) {
            "Verification requires fresh screen evidence"
        }
        stage = if (matchedExpectedOutcome) VisionStage.VERIFIED else VisionStage.FAILED
    }
}
