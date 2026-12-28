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
    private val weaknesses: () -> List<WeaknessFinder.Weakness>,
    private val journal: (CommitGate) -> HistoryJournal?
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

    override val tools = listOf(
        tool(REASON, "Use separate lines of reasoning on the owner's current question only. Call once for an explicit " +
            "request for advanced verification or multi-path/causal analysis, not ordinary conversation. " +
            "No external search; do not treat agreement as proof.",
            """{"type":"object","properties":{"kind":{"type":"string","enum":["CALCULATION","LOGIC","CAUSAL","COMPARISON","FACT","OPEN"]},"stakes":{"type":"string","enum":["LOW","NORMAL","HIGH"]}},"required":["kind","stakes"],"additionalProperties":false}""",
            ::reason),
        tool(IMPROVE, "Review repeated local verification weaknesses and run a predeclared offline synthetic strategy " +
            "experiment only when the owner asks. The journal records a proposal or rejection, never applies it. " +
            "Do not report synthetic results as live improvements.",
            EMPTY, ::improve),
        tool(DISCOVER, "Test a proposed strategy in the reviewed offline simulation and turn this turn's actual Insight " +
            "Engine items into hypotheses. Unmatched hypotheses are NOT_TESTED; never invent evidence or run arbitrary code.",
            EMPTY, ::discover)
    )
    override val toolPermissions = mapOf(REASON to ToolPermission.READ_ONLY,
        IMPROVE to ToolPermission.APPROVAL_REQUIRED, DISCOVER to ToolPermission.READ_ONLY)

    private data class Port(val turn: CognitionTurn, val allowed: () -> Boolean)
    private fun tool(name: String, description: String, schema: String,
                     run: suspend (Port, JSONObject) -> JSONObject): NativeTool = object : NativeTool {
        override val definition = ToolDefinition(name, description, JSONObject(schema))
        override suspend fun execute(arguments: JSONObject): String {
            val turn = coroutineContext[CognitionTurn] ?: return refused("NO_OWNER_TURN").toString()
            val owner = coroutineContext[PhoneIntents.Owner]
            val permit = ModulePermit.take(registry, ID)
            val savedMode = mode()
            val local = StrictLocal.on()
            val privacyGeneration = StrictLocal.generation
            val allowed = { turn.current() && permit?.holds() == true && !ScreenPolicy.stopped.get() &&
                savedMode == mode() && privacyGeneration == StrictLocal.generation &&
                (name != REASON || !local && !StrictLocal.on()) }
            if (owner?.text.isNullOrBlank() || turn.ownerText != owner?.text ||
                coroutineContext[PhoneIntents.UnattendedKey] != null || !allowed()) return refused("COGNITION_NOT_PERMITTED").toString()
            if (!turn.claim(name)) return refused("ALREADY_RUN_THIS_TURN").toString()
            return withContext(WorkLease.joined(allowed)) {
                WorkLease.require()
                val result = run(Port(turn, allowed), arguments)
                WorkLease.require()
                result.toString()
            }
        }
    }

    private suspend fun reason(port: Port, args: JSONObject): JSONObject {
        val text = port.turn.ownerText.orEmpty()
        if (text.length !in 1..6000 || SecretFilter.isSecret(text)) return refused("UNSAFE_OR_LONG_QUESTION")
        val kind = enumValues<TaskKind>().singleOrNull { it.name == args.opt("kind") } ?: return refused("INVALID_KIND")
        val stakes = enumValues<Stakes>().singleOrNull { it.name == args.opt("stakes") } ?: return refused("INVALID_STAKES")
        val provider = CognitiveProvider(port.turn.provider, port.allowed)
        val stop = { !port.allowed() }
        return if (kind == TaskKind.CAUSAL) {
            val f = DeepCausalEngine(ModelCausalReader(provider), ModelDeepPath(provider, "selected-route"), stop)
                .solve(text, DeepCausalPlan(stakes, 1))
            port.turn.recordReason(f.verdict)
            reasonResult(f.verdict, f.answer, f.disagreement, f.requiresIndependentReview)
        } else {
            val task = TaskProfile(kind, stakes)
            val effort = ThinkingPlan.effort(task).let { it.copy(maxPaths = it.maxPaths.coerceAtMost(3)) }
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
            val f = MetacognitiveEngine(ModelPaths(provider, text, "selected-route"),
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

    private suspend fun improve(port: Port, args: JSONObject): JSONObject {
        if (args.length() != 0) return refused("INVALID_ARGUMENTS")
        val learning = LearningPermit.of(registry) ?: return refused("LEARNING_DISABLED")
        val approved = { port.allowed() && learning.holds() }
        val proof = port.turn.reasonEvidence
        val current = proof?.takeIf { it.refuted > 0 }?.let {
            WeaknessFinder.Weakness(WeaknessFinder.Source.AUDIT, "P15_LITERAL_REFUTATION",
                it.refuted, it.decisiveChecks, false)
        }
        // Device-wide logs are not project-scoped; a project may use only this turn's own proof.
        val target = current ?: if (coroutineContext[ChatProject]?.name == "") weaknesses().firstOrNull {
            !it.critical && it.source == WeaknessFinder.Source.FAILURE_LOG &&
                (it.reference.startsWith("LOW_VERIFICATION:") || it.reference.startsWith("REVISION_DISCARDED:"))
        } else null
        if (target == null) return refused("NO_ELIGIBLE_WEAKNESS_IN_SCOPE")
        val gate = CommitGate { step ->
            if (!approved()) false else LearningPermit.gate(listOf(learning)).commit {
                if (!approved()) throw CancellationException("Lab permit expired")
                step()
            }
        }
        val store = journal(gate) ?: return refused("LAB_HISTORY_UNAVAILABLE")
        // Persist only a digest of the observed weakness identity; never the logged key or examples.
        val safe = target.copy(reference = ImprovementHistory.digest(target.reference))
        val report = ControlledLab.review(store, safe) { !approved() }
        if (approved() && report.state == ImprovementEngine.State.PROPOSED)
            port.turn.recordProposal(report.search?.chosen)
        return ControlledLab.result(report)
    }

    private suspend fun discover(port: Port, args: JSONObject): JSONObject {
        if (args.length() != 0) return refused("INVALID_ARGUMENTS")
        val ideas = port.turn.hypotheses()
        val proposed = port.turn.proposal
        if (ideas.isEmpty() && proposed == null) return refused("NO_CURRENT_TYPED_HYPOTHESIS")
        val result = ControlledLab.discover(ideas, proposed) { !port.allowed() }
        return JSONObject().put("ok", !result.stopped).put("status", if (result.stopped) "STOPPED" else "COMPLETE")
            .put("scope", "OFFLINE_SIMULATION_OR_NOT_TESTED").put("trials", result.trialsUsed)
            .put("findings", JSONArray(result.findings.map { f ->
                JSONObject().put("id", f.hypothesis.id).put("statement", SecretFilter.mask(f.hypothesis.statement))
                    .put("outcome", f.outcome.name).put("trials", f.trials).put("failed_trials", f.failedTrials)
                    .put("gain", f.meanGain ?: JSONObject.NULL).put("worth", f.worth)
            })).put("note", "No field experiment, live research or claim of novelty.")
    }

    private fun refused(code: String) = JSONObject().put("ok", false).put("status", "REFUSED").put("code", code)

    companion object {
        const val ID = "advanced-cognition"
        const val REASON = "advanced_reason"
        const val IMPROVE = "controlled_improvement"
        const val DISCOVER = "discovery_trial"
        private const val EMPTY = """{"type":"object","properties":{},"additionalProperties":false}"""
    }
}
