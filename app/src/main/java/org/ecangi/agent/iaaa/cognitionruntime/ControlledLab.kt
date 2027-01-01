package org.ecangi.agent.iaaa.cognitionruntime

import org.ecangi.agent.iaaa.improve.*
import org.ecangi.agent.iaaa.discovery.*
import org.json.JSONObject

/**
 * A predeclared, bounded offline benchmark of strategy allocation. This measures the synthetic rules only,
 * not model intelligence, field evidence or live application performance. No candidate can change settings.
 */
internal object ControlledLab {
    private const val BASELINE_REVIEW = 90
    private const val TRAINING = 16
    private const val HOLDOUT = 20
    private const val SEED = 41L
    private const val TRIALS = 128
    private const val TRAIN_REVIEW = 95
    private const val MAX_FIXTURE_EFFORT = 8
    private const val MIN_HELD_EFFORT = 4
    private const val HELD_EFFORT_VARIANTS = 5
    private const val HELD_REVIEW_GROUP = 10
    private const val CANDIDATES = 8
    private const val RANDOM_CASES = 6
    private const val FIRST_HALVING_CASES = 3
    private const val LATER_HALVING_CASES = 4
    private const val CASE_BUDGET = 10L
    private const val METHOD_BUDGET = 640L
    private const val HOLDOUT_BUDGET = 20_000L
    private const val MIN_SYNTHETIC_GAIN = 0.05
    private const val DISCOVERY_SEED = 8291L
    val baseline = StrategySettings(MIN_PATHS, MIN_PATHS, BASELINE_REVIEW)
    private val training = (0 until TRAINING).map {
        SandboxTask("train-$it", "training", MIN_PATHS + it % MAX_PATHS, MIN_PATHS + it / MAX_PATHS,
            MAX_FIXTURE_EFFORT, TRAIN_REVIEW)
    }
    private val held = (0 until HOLDOUT).map {
        SandboxTask("held-$it", "logic", 2, 1 + it % 2, MIN_HELD_EFFORT + it / 2 % HELD_EFFORT_VARIANTS,
            MIN_REVIEW + it / HELD_REVIEW_GROUP * REVIEW_STEP)
    }
    private val plan = SearchPlan(TRAINING, CANDIDATES, RANDOM_CASES,
        listOf(FIRST_HALVING_CASES, LATER_HALVING_CASES, LATER_HALVING_CASES), SEED,
        CostLimits(CASE_BUDGET, METHOD_BUDGET, HOLDOUT_BUDGET, 0))
    private val evaluator = StrategyEvaluator { strategy, task, _ ->
        Evaluation((task as SandboxTask).evaluate(strategy), 1L)
    }

    fun review(journal: HistoryJournal, weakness: WeaknessFinder.Weakness, knobs: Set<StrategyKnob>,
               stopped: () -> Boolean): ImprovementEngine.Report =
        ImprovementEngine.run(journal, ImprovementRun(training, held, plan, setOf("logic"),
            WeaknessTarget(weakness, knobs), "runtime-sandbox"), evaluator,
            System::currentTimeMillis, stopped)

    internal fun reservedFingerprints(): Set<String> = (training + held).map { it.fingerprint() }.toSet()

    /** The preregistered finite catalogue is disjoint by content, not just by id or seed. */
    internal fun discoveryDomain(): List<SandboxTask> {
        val reserved = reservedFingerprints()
        return (MIN_PATHS..MAX_PATHS).flatMap { paths ->
            (MIN_PATHS..MAX_PATHS).flatMap { depth ->
                (2..MAX_FIXTURE_EFFORT).flatMap { effort ->
                    (MIN_REVIEW..MAX_REVIEW step REVIEW_STEP).map { review ->
                        SandboxTask("experiment", "synthetic", paths, depth, effort, review)
                    }
                }
            }
        }.filterNot { it.fingerprint() in reserved }
    }

    /** Independent simulation stream, distinct from the training/holdout. The hypothesis is explicitly synthetic. */
    suspend fun discover(
        ideas: List<Hypothesis>, proposal: StrategySettings?, stopped: () -> Boolean
    ): DiscoveryReport {
        val tests = linkedMapOf<Hypothesis, Experiment?>()
        ideas.forEach { tests[it.copy(prediction = null)] = null }
        if (proposal != null) {
            val h = Hypothesis("strategy-lab", "A proposed allocation improves synthetic strategy feasibility",
                Prediction("synthetic feasibility fraction", MIN_SYNTHETIC_GAIN))
            val domain = discoveryDomain()
            tests[h] = PairedSimulation { random, changed ->
                val task = domain[random.nextInt(domain.size)]
                if (task.evaluate(if (changed) proposal else baseline)) 1.0 else 0.0
            }
        }
        return DiscoveryEngine(DiscoveryPlan(TRIALS), stopped).run(tests, DISCOVERY_SEED)
    }

    fun result(report: ImprovementEngine.Report, readBack: Boolean): JSONObject {
        val completed = report.state == ImprovementEngine.State.PROPOSED || report.state == ImprovementEngine.State.REJECTED
        return JSONObject().put("ok", completed && readBack)
        .put("status", if (completed && !readBack) "HISTORY_READBACK_UNVERIFIED" else report.state.name)
        .put("readBack", completed && readBack)
        .put("scope", "SYNTHETIC_OFFLINE_ONLY")
        .put("applied", false)
        .put("baseline_passed", report.gate?.baselinePassed ?: JSONObject.NULL)
        .put("candidate_passed", report.gate?.candidatePassed ?: JSONObject.NULL)
        .put("anchor", report.anchor?.head ?: JSONObject.NULL)
        .put("note", "Not an accepted improvement or a live model comparison. Independent review required.")
    }
}
