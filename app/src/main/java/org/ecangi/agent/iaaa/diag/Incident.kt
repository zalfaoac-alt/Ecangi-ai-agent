package org.ecangi.agent.iaaa.diag

import java.security.MessageDigest

/** Phase 5A incident model: severity, lifecycle, root-cause class and a fingerprint that groups the same cause. */
data class Incident(
    val fingerprint: String, val component: String, val rule: String, val severity: Severity, val title: String,
    val expected: String = "", val observed: String = "", val evidence: List<String> = emptyList(),
    val cause: Cause = Cause.UNKNOWN, val status: Status = Status.DETECTED, val count: Int = 1,
    val firstSeen: Long = 0, val lastSeen: Long = 0, val builds: List<String> = emptyList(), val traceId: String = "",
    /** The task or goal the incident is about; when it no longer exists, a passing rule proves nothing (F08). */
    val subject: String = "",
    /** What became of it: each change of [status], when, and in which version. The newest [MOST_STEPS]. */
    val history: List<Step> = emptyList()
) {
    data class Step(val status: Status, val at: Long, val build: String)

    /** Moves to [next] and remembers it; the same status again is no step. */
    fun moved(next: Status, at: Long, build: String): Incident =
        if (next == status && history.isNotEmpty()) this
        else copy(status = next, history = (history + Step(next, at, build)).takeLast(MOST_STEPS))

    /** How often it came back after it had been proven gone. */
    val returns: Int get() = history.count { it.status == Status.REOPENED }

    enum class Severity { P0, P1, P2, P3, P4 }
    enum class Status { DETECTED, TRIAGED, FIX_PROPOSED, FIX_DEPLOYED, VERIFICATION_PENDING, VERIFIED_RESOLVED, REOPENED, INSUFFICIENT_EVIDENCE }
    enum class Cause { CONFIRMED, PROBABLE, UNKNOWN, INSUFFICIENT_EVIDENCE }

    val open get() = status != Status.VERIFIED_RESOLVED

    companion object {
        const val MOST_STEPS = 20

        /** CI build number carried in the build id ("name@sha#N"); 0 = unknown (local build or older id). */
        fun buildNumber(build: String): Int = build.substringAfterLast('#', "").toIntOrNull() ?: 0

        /** Same component, rule, exception type, top frames and code = same cause. */
        fun fingerprint(component: String, rule: String, exceptionType: String = "", frames: List<String> = emptyList(), code: String = ""): String {
            val key = listOf(component, rule, exceptionType, frames.take(3).joinToString(">"), code).joinToString("|")
            return MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
        }

        /** Which files a reviewer should open first, per component (keeps reviews from re-reading the repository). */
        val FILES = mapOf(
            "crash" to "the frames listed in the evidence",
            "execution" to "iaaa/execution/TaskRunner.kt, ExecutionStore.kt, ExecutionWorker.kt, TaskMachine.kt",
            "verification" to "iaaa/execution/StepVerifier.kt, cleanv2/ActionHonesty.kt",
            "goals" to "iaaa/execution/GoalStore.kt, GoalPlanner.kt, TaskOrder.kt",
            "approvals" to "iaaa/execution/ExecutionPolicy.kt, TaskRunner.approve, cleanv2/components/LongTasksPanel.kt",
            "storage" to "iaaa/deepmemory/SecureJson.kt, DeviceKey.kt, the store named in the evidence",
            "provider" to "iaaa/DeepSeekNativeProvider.kt, ModelTransportRetry, ProviderFailure.kt",
            "tools" to "the tool named in the evidence, iaaa/selfimprove/FailureLog.kt",
            "process" to "ApplicationExitInfo reason in the evidence; memory/ANR: the screen or worker active at that time",
            "performance" to "the place named in the evidence, iaaa/perf/PaceRules.kt, PaceWatch.kt",
            "background" to "the worker named in the evidence and the frames under it",
            "connector" to "iaaa/composio/ComposioClient.kt, GmailFolders.kt, iaaa/mcp/McpTransport.kt, iaaa/diag/ServiceWatch.kt",
            "update" to "iaaa/governance/UpdateCheck.kt",
            "diagnostics" to "iaaa/diag/*"
        )
    }
}
