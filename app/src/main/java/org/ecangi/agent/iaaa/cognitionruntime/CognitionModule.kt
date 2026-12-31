package org.ecangi.agent.iaaa.cognitionruntime

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.deepmemory.ChatProject
import org.ecangi.agent.iaaa.deepmemory.CommitGate
import org.ecangi.agent.iaaa.deepmemory.SecretFilter
import org.ecangi.agent.iaaa.governance.StrictLocal
import org.ecangi.agent.iaaa.improve.*
import org.ecangi.agent.iaaa.learning.ExperienceStore
import org.ecangi.agent.iaaa.learning.LearningPermit
import org.ecangi.agent.iaaa.metacog.*
import org.ecangi.agent.iaaa.modules.*
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.provider.FreeProviderPolicy
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.selfimprove.FailureLog
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import kotlin.coroutines.coroutineContext

internal class CognitionModule(
    private val registry: ModuleRegistry,
    private val mode: () -> String,
    weaknesses: () -> List<WeaknessFinder.Weakness>,
    journal: (CommitGate) -> HistoryJournal?
) : AgentModule {
    constructor(context: Context, registry: ModuleRegistry) : this(registry,
        { FreeProviderPolicy(context).let { "${it.mode.name}:${it.generation}" } },
        { WeaknessFinder.rank(FailureLog(File(context.filesDir, "improvement_log.json")).strict(),
            ExperienceStore(File(context.filesDir, ExperienceStore.FILE_NAME)).load(), emptyList(),
            LocalDate.now(), System.currentTimeMillis()) },
        { gate -> openCognitionJournal(File(context.noBackupFilesDir, "cognition-lab"), gate) })

    override val id = ID
    override val name = "Advanced Cognition / التفكير المتقدم"
    override val description = "Reason by separate paths, inspect weaknesses and test proposals offline; never apply changes."
    override val risk = ModuleRisk.LOW
    override val androidPermissions = emptyList<String>()
    override fun start() = Unit
    override fun stop() = check(LearningPermit.settle()) { "The final lab journal write is still ending" }

    private val execution = CognitionExecution(registry, weaknesses, journal)
    override val tools = listOf(
        tool(REASON, "Use separate lines of reasoning on the owner's current question only. Call once for an explicit " +
            "request for advanced verification or multi-path/causal analysis, not ordinary conversation. " +
            "Kind CAUSAL is only for a causal question that yes or no answers; a question that asks why or how is OPEN. " +
            "Additional provider paths require the owner's light approval. No external search; do not treat agreement as proof.",
            """{"type":"object","properties":{"kind":{"type":"string","enum":["CALCULATION","LOGIC","CAUSAL","COMPARISON","FACT","OPEN"]},"stakes":{"type":"string","enum":["LOW","NORMAL","HIGH"]}},"required":["kind","stakes"],"additionalProperties":false}""",
            execution::reason),
        tool(IMPROVE, "Review repeated local verification weaknesses and run a predeclared offline synthetic strategy " +
            "experiment only when the owner asks. The journal records a proposal or rejection, never applies it. " +
            "Do not report synthetic results as live improvements.",
            EMPTY, execution::improve),
        tool(DISCOVER, "Test a proposed strategy in the reviewed offline simulation and turn this turn's actual Insight " +
            "Engine items into hypotheses. Unmatched hypotheses are NOT_TESTED; never invent evidence or run arbitrary code.",
            EMPTY, execution::discover)
    )
    override val toolPermissions = mapOf(REASON to ToolPermission.APPROVAL_REQUIRED,
        IMPROVE to ToolPermission.APPROVAL_REQUIRED, DISCOVER to ToolPermission.READ_ONLY)

    private fun tool(name: String, description: String, schema: String,
                     run: suspend (CognitionPort, JSONObject) -> JSONObject): NativeTool = object : NativeTool {
        override val definition = ToolDefinition(name, description, JSONObject(schema))
        override suspend fun execute(arguments: JSONObject): String {
            val turn = coroutineContext[CognitionTurn]
            val port = turn?.let { openPort(name, it) }
            return when {
                turn == null -> refused("NO_OWNER_TURN").toString()
                port == null -> refused("COGNITION_NOT_PERMITTED").toString()
                !turn.claim(name) -> refused("ALREADY_RUN_THIS_TURN").toString()
                else -> withContext(WorkLease.joined(port.allowed)) {
                    WorkLease.require()
                    val result = run(port, arguments)
                    WorkLease.require()
                    port.turn.deferMissingPrerequisite(name, result.optString("code"))
                    result.toString()
                }
            }
        }
    }

    private suspend fun openPort(name: String, turn: CognitionTurn): CognitionPort? {
        val owner = coroutineContext[PhoneIntents.Owner]
        val permit = ModulePermit.take(registry, ID)
        val savedMode = mode()
        val local = StrictLocal.on()
        val privacyGeneration = StrictLocal.generation
        val allowed = { turn.current() && permit?.holds() == true && !ScreenPolicy.stopped.get() &&
            savedMode == mode() && privacyGeneration == StrictLocal.generation &&
            (name != REASON || !local && !StrictLocal.on()) }
        val foreground = !owner?.text.isNullOrBlank() && turn.ownerText == owner?.text &&
            coroutineContext[PhoneIntents.UnattendedKey] == null
        return CognitionPort(turn, allowed).takeIf { foreground && allowed() }
    }

    companion object {
        const val ID = "advanced-cognition"
        const val REASON = "advanced_reason"
        const val IMPROVE = "controlled_improvement"
        const val DISCOVER = "discovery_trial"
        private const val EMPTY = """{"type":"object","properties":{},"additionalProperties":false}"""
    }
}

private data class CognitionPort(val turn: CognitionTurn, val allowed: () -> Boolean)

private fun refused(code: String) = JSONObject().put("ok", false).put("status", "REFUSED").put("code", code)

/** Executes only after the registry, owner turn and current lease admit a request. */
private class CognitionExecution(
    private val registry: ModuleRegistry,
    private val weaknesses: () -> List<WeaknessFinder.Weakness>,
    private val journal: (CommitGate) -> HistoryJournal?
) {
    suspend fun reason(port: CognitionPort, args: JSONObject): JSONObject {
        val text = port.turn.ownerText.orEmpty()
        val kind = enumValues<TaskKind>().singleOrNull { it.name == args.opt("kind") }
        val stakes = enumValues<Stakes>().singleOrNull { it.name == args.opt("stakes") }
        return when {
            text.length !in 1..MAX_QUESTION || SecretFilter.isSecret(text) -> refused("UNSAFE_OR_LONG_QUESTION")
            kind == null -> refused("INVALID_KIND")
            stakes == null -> refused("INVALID_STAKES")
            else -> solveReason(port, text, kind, stakes)
        }
    }

    private suspend fun solveReason(port: CognitionPort, text: String, kind: TaskKind, stakes: Stakes): JSONObject {
        val provider = CognitiveProvider(port.turn.provider, port.allowed)
        val stop = { !port.allowed() }
        return if (kind == TaskKind.CAUSAL) {
            val f = DeepCausalEngine(ModelCausalReader(provider, port.turn.reasonContext),
                ModelDeepPath(provider, "selected-route", port.turn.reasonContext), stop)
                .solve(text, DeepCausalPlan(stakes, 1))
            port.turn.recordReason(f.verdict)
            reasonResult(f.verdict, f.answer, f.disagreement, f.requiresIndependentReview)
        } else {
            val task = TaskProfile(kind, stakes)
            val effort = ThinkingPlan.effort(task).let { it.copy(maxPaths = it.maxPaths.coerceAtMost(MAX_REASON_PATHS)) }
            val checker = if (kind == TaskKind.CALCULATION) NativeArithmeticProof.forQuestion(text) else null
            var decisive = 0
            var refuted = 0
            val measured = AnswerChecker { answer ->
                checker?.check(answer)?.also {
                    if (it.decisive && port.allowed()) {
                        decisive++
                        if (!it.passed) refuted++
                    }
                }
            }
            val f = MetacognitiveEngine(ModelPaths(provider, text, "selected-route", port.turn.reasonContext),
                checker = measured, stopped = stop).solve(task, effort)
            port.turn.recordReason(f.verdict, decisive, refuted)
            reasonResult(f.verdict, f.answer, f.verdict == Verdict.DISPUTED, stakes == Stakes.HIGH)
                .put("paths", f.paths.size).put("evidence", f.evidence ?: JSONObject.NULL)
        }
    }

    private fun reasonResult(verdict: Verdict, answer: String?, disputed: Boolean, highStakes: Boolean) =
        JSONObject().put("ok", answer != null && verdict != Verdict.STOPPED)
            .put("status", verdict.name).put("answer", answer?.let(SecretFilter::mask) ?: JSONObject.NULL)
            .put("disagreement", disputed).put("independent_review_required", highStakes || verdict != Verdict.VERIFIED)
            .put("note", "Agreement is not proof. No new source was fetched.")

    suspend fun improve(port: CognitionPort, args: JSONObject): JSONObject {
        val learning = LearningPermit.of(registry)
        return when {
            args.length() != 0 -> refused("INVALID_ARGUMENTS")
            learning == null -> refused("LEARNING_DISABLED")
            else -> runImprovement(port, learning)
        }
    }

    private suspend fun currentWeakness(turn: CognitionTurn): WeaknessFinder.Weakness? {
        val proof = turn.reasonEvidence
        val current = proof?.takeIf { it.refuted > 0 }?.let {
            WeaknessFinder.Weakness(WeaknessFinder.Source.AUDIT, "P15_LITERAL_REFUTATION",
                it.refuted, it.decisiveChecks, false)
        }
        // Device-wide logs are not project-scoped; a project may use only this turn's own proof.
        return current ?: if (coroutineContext[ChatProject]?.name == "") weaknesses().firstOrNull {
            !it.critical && it.source == WeaknessFinder.Source.FAILURE_LOG &&
                (it.reference.startsWith("LOW_VERIFICATION:") || it.reference.startsWith("REVISION_DISCARDED:"))
        } else null
    }

    private suspend fun runImprovement(port: CognitionPort, learning: LearningPermit): JSONObject {
        val approved = { port.allowed() && learning.holds() }
        val target = currentWeakness(port.turn) ?: return refused("NO_ELIGIBLE_WEAKNESS_IN_SCOPE")
        val gate = CommitGate { step ->
            if (!approved()) false else LearningPermit.gate(listOf(learning)).commit {
                if (!approved()) throw CancellationException("Lab permit expired")
                step()
            }
        }
        val store = journal(gate)
        return if (store == null) refused("LAB_HISTORY_UNAVAILABLE") else evaluateLab(port, target, store, approved)
    }

    private fun evaluateLab(port: CognitionPort, target: WeaknessFinder.Weakness, store: HistoryJournal,
                            approved: () -> Boolean): JSONObject {
        // Persist only a digest of the observed weakness identity; never the logged key or examples.
        val safe = target.copy(reference = ImprovementHistory.digest(target.reference))
        val knobs = if (target.reference.startsWith("LOW_VERIFICATION:"))
            setOf(StrategyKnob.RETRIEVAL_DEPTH, StrategyKnob.REVIEW_THRESHOLD)
        else setOf(StrategyKnob.PATHS, StrategyKnob.REVIEW_THRESHOLD)
        val report = ControlledLab.review(store, safe, knobs) { !approved() }
        val after = store.read()
        val readBack = after != null && report.anchor == after.anchor &&
            ImprovementHistory.restore(after.records, after.anchor) != null
        if (approved() && readBack && report.state == ImprovementEngine.State.PROPOSED)
            port.turn.recordProposal(report.search?.chosen)
        return ControlledLab.result(report, readBack)
    }

    suspend fun discover(port: CognitionPort, args: JSONObject): JSONObject {
        val ideas = port.turn.hypotheses()
        val proposed = port.turn.proposal
        return when {
            args.length() != 0 -> refused("INVALID_ARGUMENTS")
            ideas.isEmpty() && proposed == null -> refused("NO_CURRENT_TYPED_HYPOTHESIS")
            else -> discoveryResult(ControlledLab.discover(ideas, proposed) { !port.allowed() })
        }
    }

    private fun discoveryResult(result: org.ecangi.agent.iaaa.discovery.DiscoveryReport) =
        JSONObject().put("ok", !result.stopped).put("status", if (result.stopped) "STOPPED" else "COMPLETE")
            .put("scope", "OFFLINE_SIMULATION_OR_NOT_TESTED").put("trials", result.trialsUsed)
            .put("findings", JSONArray(result.findings.map { f ->
                JSONObject().put("id", f.hypothesis.id).put("statement", SecretFilter.mask(f.hypothesis.statement))
                    .put("outcome", f.outcome.name).put("trials", f.trials).put("failed_trials", f.failedTrials)
                    .put("gain", f.meanGain ?: JSONObject.NULL).put("worth", f.worth)
            })).put("note", "No field experiment, live research or claim of novelty.")

    private companion object {
        const val MAX_QUESTION = 6000
        const val MAX_REASON_PATHS = 3
    }
}
