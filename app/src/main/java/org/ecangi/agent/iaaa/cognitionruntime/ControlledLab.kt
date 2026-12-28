package org.ecangi.agent.iaaa.cognitionruntime

import org.ecangi.agent.iaaa.improve.*
import org.ecangi.agent.iaaa.discovery.*
import org.json.JSONObject
import kotlin.random.Random

/**
 * A predeclared, bounded offline benchmark of strategy allocation. This measures the synthetic rules only,
 * not model intelligence, field evidence or live application performance. No candidate can change settings.
 */
internal object ControlledLab {
    val baseline = StrategySettings(1, 1, 90)
    private const val TRAINING = 16
    private const val HOLDOUT = 20
    private const val SEED = 41L
    private const val TRIALS = 128
    private val training = (0 until TRAINING).map {
        SandboxTask("train-$it", "training", 1 + it % 4, 1 + it / 4, 8, 95)
    }
    private val held = (0 until HOLDOUT).map {
        SandboxTask("held-$it", "logic", 2, 1 + it % 2, 4 + it / 2 % 5, 80 + it / 10 * 5)
    }
    private val plan = SearchPlan(TRAINING, 8, 6, listOf(3, 4, 4), SEED, CostLimits(10, 640, 20_000, 0))
    private val evaluator = StrategyEvaluator { strategy, task, _ ->
        Evaluation((task as SandboxTask).evaluate(strategy), 1L)
    }

    fun review(journal: HistoryJournal, weakness: WeaknessFinder.Weakness, stopped: () -> Boolean): ImprovementEngine.Report =
        ImprovementEngine.run(journal, ImprovementRun(training, held, plan, setOf("logic"),
            WeaknessTarget(weakness, StrategyKnob.entries.toSet()), "runtime-sandbox"), evaluator,
            System::currentTimeMillis, stopped)

    /** Independent simulation stream, distinct from the training/holdout. The hypothesis is explicitly synthetic. */
    suspend fun discover(
        ideas: List<Hypothesis>, proposal: StrategySettings?, stopped: () -> Boolean
    ): DiscoveryReport {
        val tests = linkedMapOf<Hypothesis, Experiment?>()
        ideas.forEach { tests[it.copy(prediction = null)] = null }
        if (proposal != null) {
            val h = Hypothesis("strategy-lab", "A proposed allocation improves synthetic strategy feasibility",
                Prediction("synthetic feasibility fraction", 0.05))
            tests[h] = PairedSimulation { random: Random, changed: Boolean ->
                val task = SandboxTask("experiment", "synthetic", random.nextInt(1, 5),
                    random.nextInt(1, 5), random.nextInt(2, 9), 80 + random.nextInt(0, 5) * 5)
                if (task.evaluate(if (changed) proposal else baseline)) 1.0 else 0.0
            }
        }
        return DiscoveryEngine(DiscoveryPlan(TRIALS), stopped).run(tests, 8291L)
    }

    fun result(report: ImprovementEngine.Report) = JSONObject()
        .put("ok", report.state == ImprovementEngine.State.PROPOSED || report.state == ImprovementEngine.State.REJECTED)
        .put("status", report.state.name)
        .put("scope", "SYNTHETIC_OFFLINE_ONLY")
        .put("applied", false)
        .put("baseline_passed", report.gate?.baselinePassed ?: JSONObject.NULL)
        .put("candidate_passed", report.gate?.candidatePassed ?: JSONObject.NULL)
        .put("anchor", report.anchor?.head ?: JSONObject.NULL)
        .put("note", "Not an accepted improvement or a live model comparison. Independent review required.")
}
