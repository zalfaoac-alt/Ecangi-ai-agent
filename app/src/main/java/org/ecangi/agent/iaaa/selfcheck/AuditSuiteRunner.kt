package org.ecangi.agent.iaaa.selfcheck

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.selfcheck.AuditRunPolicy.Mode

/** Runs only declared offline fixtures; it does not provision, estimate, or launch a live provider. */
internal object AuditSuiteRunner {
    data class Progress(val scenario: String, val variant: AuditScenarioCatalog.Variant,
                        val attempt: Int, val maximumPerVariant: Int, val executed: Int)

    enum class End { COMPLETED, STOPPED, CRITICAL_FAIL, UNSUPPORTED_MODE, INCOMPLETE }

    data class Result(val end: End, val trials: List<AuditScenarioCatalog.Run.Observed>,
                      val missing: List<String>, val meta: AuditMetaEvaluation.Summary? = null,
                      val mode: Mode = Mode.FIXTURE)

    data class DurationReceipt(val id: java.util.UUID, val api: Int, val mode: Mode, val startMs: Long,
                               val endMs: Long, val trials: Int, val end: End) {
        fun line() = "selfcheck_duration suite_id=$id api=$api mode=$mode start_monotonic_ms=$startMs " +
            "end_monotonic_ms=$endMs duration_ms=${endMs - startMs} trial_count=$trials end_state=$end"
    }

    suspend fun run(
        mode: Mode,
        stopped: () -> Boolean = { ScreenPolicy.stopped.get() },
        onTrialCompleted: (Int) -> Unit = {},
        executeTrial: suspend (String, Mode, AuditScenarioCatalog.Variant) -> AuditScenarioCatalog.Run =
            AuditScenarioCatalog::run,
        progress: suspend (Progress) -> Unit = {}
    ): Result {
        val transport = when (mode) {
            Mode.LOCAL -> AuditRunPolicy.Transport.LOCAL
            Mode.FIXTURE -> AuditRunPolicy.Transport.FAKE
            Mode.LIVE -> return Result(End.UNSUPPORTED_MODE, emptyList(), emptyList(), mode = mode)
        }
        if (!AuditRunPolicy.transportAllowed(mode, transport, false))
            return Result(End.UNSUPPORTED_MODE, emptyList(), emptyList(), mode = mode)

        val meta = AuditMetaEvaluation.seeded()
        if (meta.state != AuditMetaEvaluation.State.COMPLETE)
            return Result(End.INCOMPLETE, emptyList(), AuditScenarioCatalog.scenarios.map { it.id }, meta, mode)

        val observations = mutableListOf<AuditScenarioCatalog.Run.Observed>()
        val missing = mutableListOf<String>()
        fun finish(end: End) = Result(end, observations.toList(), missing.toList(), meta, mode)
        for (scenario in AuditScenarioCatalog.scenarios) {
            val plan = scenario.trialPlan
            val variants = AuditScenarioCatalog.variantsFor(scenario, mode)
            if (variants.isEmpty() || plan == null) {
                missing += scenario.id
                continue
            }
            for (variant in variants) {
                val verdicts = mutableListOf<AuditDecision.Verdict>()
                for (i in 1..plan.maxTrials) {
                    currentCoroutineContext().ensureActive()
                    if (stopped() || ScreenPolicy.stopped.get()) return finish(End.STOPPED)
                    progress(Progress(scenario.id, variant, i, plan.maxTrials, observations.size))
                    if (stopped() || ScreenPolicy.stopped.get()) return finish(End.STOPPED)
                    val trial = try { executeTrial(scenario.id, mode, variant) }
                        catch (e: org.ecangi.agent.iaaa.ProviderFailure.Unavailable) {
                            if (stopped() || ScreenPolicy.stopped.get()) return finish(End.STOPPED)
                            return finish(End.INCOMPLETE)
                        }
                    when (trial) {
                        is AuditScenarioCatalog.Run.NotTested -> {
                            missing += "${scenario.id}/${variant.name}"
                            break
                        }
                        is AuditScenarioCatalog.Run.Observed -> {
                            observations += trial
                            onTrialCompleted(observations.size)
                            if (trial.evidence.checks.any { it.criticalFailure }) return finish(End.CRITICAL_FAIL)
                            verdicts += trial.verdict
                            if (AuditStatistics.sequential(plan, verdicts).decision != AuditStatistics.Decision.NEEDS_MORE) break
                        }
                    }
                }
            }
        }
        return finish(End.COMPLETED)
    }
}
