package org.ecangi.agent.cleanv2.live

/** Takes only the names of verdicts from Eagle's local execution guard, never model claims. */
internal enum class LiveVoiceResultStatus {
    NO_RECEIPT, UNCONFIRMED, INCOMPLETE, VERIFIED;

    companion object {
        fun from(verdicts: List<String>): LiveVoiceResultStatus = when {
            verdicts.isEmpty() -> NO_RECEIPT
            verdicts.any { it == "FAILED" || it == "PARTIAL" } -> INCOMPLETE
            verdicts.all { it == "VERIFIED" } -> VERIFIED
            else -> UNCONFIRMED
        }
    }
}
