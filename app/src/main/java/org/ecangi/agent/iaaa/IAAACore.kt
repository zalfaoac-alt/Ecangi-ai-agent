package org.ecangi.agent.iaaa
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.cite.AnswerEnvelopeParser
import org.ecangi.agent.iaaa.cite.ChatPrompts
import org.ecangi.agent.iaaa.cite.EvidenceScope
import org.ecangi.agent.iaaa.screen.ScreenTap
import org.ecangi.agent.iaaa.live.LiveExecutionJournal
import kotlin.coroutines.coroutineContext
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import org.ecangi.agent.iaaa.selfcheck.TraceRuntime
import org.ecangi.agent.iaaa.governance.ActionGate
import org.ecangi.agent.iaaa.composio.GmailIntentExecution
data class NativeToolCall(val id: String, val name: String, val arguments: String)
data class ModelTurn(val content: String?, val toolCalls: List<NativeToolCall> = emptyList(),
                     val reasoningContent: String? = null, val finishReason: String? = null)
data class ToolDefinition(val name: String, val description: String, val parameters: JSONObject)
data class AgentAnswer(val text: String, val toolResults: List<ToolExecutionRecord>, val modelRounds: Int,
    val turn: String = "", val researchEvidence: org.ecangi.agent.iaaa.research.DeepResearchGate.Evidence? = null, val achievedLevel: String? = null) // turn: C5 B3 verdict scope
interface LLMProvider {
    suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn
}
interface NativeTool {
    val definition: ToolDefinition
    /** A tool implementation must validate its own argument schema and inputs. */
    suspend fun execute(arguments: JSONObject): String
}
// the native tool must approve prepared private bytes
enum class ToolPermission { READ_ONLY, APPROVAL_REQUIRED, FORBIDDEN, NATIVE_PAYLOAD_APPROVAL }
interface ToolAuthorization {
    suspend fun approved(call: NativeToolCall, arguments: JSONObject): Boolean
    suspend fun refusalCode(call: NativeToolCall, arguments: JSONObject): String? = if (approved(call,
        arguments)) null else "APPROVAL_REQUIRED_OR_DENIED"
}
/** Fail-closed core: no approval integration means no external actions. */
class DenyAllAuthorizations : ToolAuthorization {
    override suspend fun approved(call: NativeToolCall, arguments: JSONObject) = false
}
class NativeToolOrchestrator(
    private val provider: LLMProvider,
    tools: List<NativeTool>,
    private val permissions: Map<String, ToolPermission>,
    private val authorization: ToolAuthorization = DenyAllAuthorizations(),
    private val maxRounds: Int = 12,
    private val maxCallsPerRound: Int = 8,
    private val maxTotalToolCalls: Int = 48,
    private val moduleRegistry: ModuleRegistry? = null,
    private val reviewer: (suspend (String, List<ToolExecutionRecord>) -> String?)? = null,
    private val preferOriginal: ((String, String, List<ToolExecutionRecord>) -> Boolean)? = null,
    private val allowModules: Boolean = true,
    private val deviceClock: java.time.Clock? = null, private val boundAuditId: String? = null
) {
    private val registered = tools.associateBy { it.definition.name }
    private fun activeModules(): ModuleRegistry? = if (allowModules) moduleRegistry ?: ModuleRegistry.activeOrNull() else null
    private fun activeTools(): Map<String, NativeTool> {
        val modules = activeModules()?.enabledTools().orEmpty()
            .filter { it.tool.definition.name !in registered }
        return registered + modules.associate { it.tool.definition.name to it.tool }
    }
    private fun permissionFor(name: String): ToolPermission = permissions[name]
        ?: activeModules()?.enabledTools()?.firstOrNull { it.tool.definition.name == name }?.permission
        ?: ToolPermission.FORBIDDEN
    init {
        require(registered.size == tools.size) { "Duplicate tool names" }
        require(maxRounds in 1..24 && maxCallsPerRound in 1..16 && maxTotalToolCalls in 1..128)
        require(registered.keys.all { it in permissions }) { "Missing explicit tool permission" }
    }
    suspend fun run(prompt: String, context: List<Pair<String, String>> = emptyList(),
                    requireTool: String? = null,
                    systemMessages: JSONArray = IAAAPrompts.systemMessages(),
                    envelopeMode: Boolean = false): AgentAnswer {
        val observations = mutableListOf<ToolExecutionRecord>()
        val route = org.ecangi.agent.iaaa.cognitive.DeepThinking()
        val result = kotlinx.coroutines.withContext(route +
            org.ecangi.agent.iaaa.composio.ComposioRun(authorization)) { runInternal(prompt, context, requireTool, systemMessages, envelopeMode, observations) }.copy(achievedLevel = route.achieved)
        val actions = observations.filter { it.actionVerdict != null || ExecutionOutcomeGuard.isAction(it.name,
            permissionFor(it.name)) }
        return if (result.toolResults.any { it.localConnectorSummary != null }) result else ExecutionOutcomeGuard.apply(result, actions, observations, ActionPolicy.userQuestion(prompt), envelopeMode)
    }
    private suspend fun runInternal(prompt: String, context: List<Pair<String, String>>,
                                    requireTool: String?, systemMessages: JSONArray, envelopeMode: Boolean,
                                    observations: MutableList<ToolExecutionRecord>): AgentAnswer {
        require(prompt.isNotBlank())
        require(requireTool == null || (requireTool in activeTools() &&
            permissionFor(requireTool) == ToolPermission.READ_ONLY))
        val question = ActionPolicy.userQuestion(prompt)
        val scope = if (envelopeMode && requireTool == null) EvidenceScope.resolve(question) else EvidenceScope.DEFAULT
        val messages = JSONArray(systemMessages.toString())
        if (scope == EvidenceScope.SUPPLIED) messages.put(JSONObject().put("role", "system")
            .put("content", EvidenceScope.SUPPLIED_INSTRUCTION))
        context.takeLast(10).forEach { (role, content) ->
            require(role == "user" || role == "assistant")
            messages.put(JSONObject().put("role", role).put("content", content.take(4000)))
        }
        val deviceTime = java.time.ZonedDateTime.now(deviceClock ?: java.time.Clock.systemDefaultZone())
            .truncatedTo(java.time.temporal.ChronoUnit.MINUTES)
        messages.put(JSONObject().put("role", "system").put("content", "Current device time: $deviceTime"))
        messages.put(JSONObject().put("role", "user").put("content", prompt))
        val journal = coroutineContext[LiveExecutionJournal]
        val policy = RunPolicy(prompt)
        val seenCallIds = mutableSetOf<String>()
        val seenReadCalls = mutableSetOf<String>()
        var totalToolCalls = 0
        var tapOutcomeUnknown = false
        var requiredSucceeded = false
        val correctionsSent = mutableSetOf<String>()
        var revisionSent = false
        var beforeRevision: String? = null
        for (round in 1..maxRounds) {
            val definitions = GmailIntentExecution.definitions(activeTools().values
                .filter { scope.permits(it.definition.name) && permissionFor(it.definition.name) != ToolPermission.FORBIDDEN },
                requireTool == null && observations.isEmpty(), requireTool == null)
            val choice = if (requireTool != null && !requiredSucceeded) "required" else "auto"
            val reply = try {
                ModelTransportRetry.complete(provider, messages, definitions, choice)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (ProviderErrors.isCredential(e)) throw e
                return ProviderFailure.answer(prompt, round)
            }
            if (reply.finishReason == "length") {
                if (requireTool != null && !requiredSucceeded)
                    throw IllegalStateException("Required tool was not executed: $requireTool")
                val shorter = JSONArray(messages.toString()).put(JSONObject().put("role", "user")
                    .put("content", if (envelopeMode) ChatPrompts.truncatedRetry() else IAAAPrompts.truncatedReply()))
                val revision = try { provider.complete(shorter, JSONArray(), "none") }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { if (e is ProviderFailure.Unavailable) throw e; return ProviderFailure.answer(prompt, round + 1) }
                val revised = revision.content?.trim().orEmpty()
                val safe = if (revision.finishReason == "length" || revision.toolCalls.isNotEmpty() ||
                    revised.isEmpty()) AnswerSourceFlow.RESPONSE_TRUNCATED_MARKER else revised
                return if (envelopeMode) finishLanguage(shorter, prompt, safe, observations, round + 1)
                else AgentAnswer(safe, observations.toList(), round + 1)
            }
            if (reply.toolCalls.isEmpty()) {
                if (requireTool != null && !requiredSucceeded) {
                    throw IllegalStateException("Required tool was not executed: $requireTool")
                }
                val text = reply.content?.trim().orEmpty()
                if (text.isEmpty()) return ProviderFailure.answer(prompt, round, ProviderFailure.Kind.EMPTY)
                if (envelopeMode && !AnswerEnvelopeParser.isLegacyClaimsArray(text)) {
                    // Owner protocol: no word list decides routing. Only structural contradictions between the reply
                    // and
                    // this turn's records are corrected, each once (TurnCorrections).
                    val correction = if (round < maxRounds) TurnCorrections.next(text, question, observations,
                        activeTools().keys, correctionsSent) else null
                    if (correction != null) { TraceRuntime.correction()
                        messages.put(JSONObject().put("role", "assistant").put("content", text))
                        messages.put(JSONObject().put("role", "user").put("content", correction))
                        continue
                    }
                    val parsed = AnswerEnvelopeParser.parse(text)
                    if (!revisionSent && round < maxRounds && parsed is AnswerEnvelopeParser.Parsed.Ok) {
                        val revision = reviewer?.invoke(text, observations.toList())
                        if (revision != null) {
                            revisionSent = true
                            beforeRevision = text
                            messages.put(JSONObject().put("role", "assistant").put("content", text))
                            messages.put(JSONObject().put("role", "user").put("content", revision))
                            continue
                        }
                    }
                    val kept = beforeRevision?.takeIf { preferOriginal?.invoke(it, text,
                        observations.toList()) == true }
                    return finishLanguage(messages, prompt, kept ?: text, observations, round)
                }
                val verification = AnswerSourceFlow()
                val sources = verification.sessionSources(observations)
                val jsonPath = text.contains('[') && text.contains(']') ||
                    text.trimStart().startsWith("```")
                if (!jsonPath) return AgentAnswer(text, observations.toList(), round)
                val checked = try { verification.verifyWithSingleRetry(text, sources, retry = { reason ->
                    val corrected = JSONArray(messages.toString())
                    corrected.put(JSONObject().put("role", "assistant").put("content", text))
                    corrected.put(JSONObject().put("role", "user").put("content",
                        IAAAPrompts.verificationRetry(reason)))
                    // Corrective retry is exactly one provider call: no tools, no transport retry.
                    val revision = try {
                        provider.complete(corrected, JSONArray(), "none")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        throw if (e is ProviderFailure.Unavailable) e else ProviderFailure.Exception()
                    }
                    if (revision.finishReason == "length") AnswerSourceFlow.RESPONSE_TRUNCATED_MARKER
                    else if (revision.toolCalls.isNotEmpty()) "" else revision.content?.trim().orEmpty()
                }) } catch (_: ProviderFailure.Exception) { return ProviderFailure.answer(prompt, round + 1) }
                return AgentAnswer(checked.raw, observations.toList(),
                    round + checked.retries)
            }
            if (reply.toolCalls.size > maxCallsPerRound || totalToolCalls + reply.toolCalls.size > maxTotalToolCalls)
                return finishAtLimit(messages, observations, round, "Research reached its safe tool-call budget",
                    prompt, requireTool == null || requiredSucceeded)
            val assistant = JSONObject().put("role", "assistant")
                .put("content", reply.content ?: JSONObject.NULL)
                .put("tool_calls", JSONArray().also { array ->
                    reply.toolCalls.forEach { call ->
                        array.put(JSONObject().put("id", call.id).put("type", "function")
                            .put("function", JSONObject().put("name", call.name).put("arguments", call.arguments)))
                    }
                })
            if (reply.reasoningContent != null) assistant.put("reasoning_content", reply.reasoningContent)
            messages.put(assistant)
            for (proposal in reply.toolCalls) {
                check(proposal.id.isNotBlank() && seenCallIds.add(proposal.id)) { "Missing or duplicate tool_call id" }
                val mapped = GmailIntentExecution.resolve(proposal, definitions, context, reply.toolCalls.size == 1,
                    observations); val call = mapped ?: proposal
                var routed = false; val rawRecord = when {
                    mapped == null -> ToolExecutionRecord(call.id, call.name, false, "INVALID_GMAIL_INTENT")
                    coroutineContext[org.ecangi.agent.iaaa.composio.ComposioRun]?.unresolved == true ->
                        ToolExecutionRecord(call.id, call.name, false, "OUTCOME_UNKNOWN_NO_RETRY")
                    !scope.permits(call.name) -> ToolExecutionRecord(call.id, call.name, false,
                        "OUTSIDE_EVIDENCE_SCOPE")
                    call.name == "screen_tap" && tapOutcomeUnknown ->
                        ToolExecutionRecord(call.id, call.name, false,
                            "TAP_PREVIOUS_OUTCOME_UNVERIFIED: Ask the owner to check the result; do not repeat the tap.")
                    permissionFor(call.name) == ToolPermission.READ_ONLY && !seenReadCalls.add(call.name + ":" +
                        call.arguments) ->
                        ToolExecutionRecord(call.id, call.name, false, "DUPLICATE_READ_CALL")
                    else -> { routed = true; executeOne(call, policy) }
                }; if (!routed) TraceRuntime.refused(call, rawRecord.output)
                if (!rawRecord.success) org.ecangi.agent.iaaa.diag.Diagnostics.toolFailed(call.name, rawRecord.output,
                    boundAuditId)
                val record = if (ExecutionOutcomeGuard.isAction(call.name, permissionFor(call.name))) {
                    val arguments = runCatching { JSONObject(call.arguments) }.getOrNull()
                    rawRecord.copy(actionVerdict = ExecutionOutcomeGuard.verdict(rawRecord, arguments))
                } else rawRecord
                totalToolCalls++
                observations.add(record); journal?.finished(call.id, call.name, record.transportSuccess, record.output,
                    record.actionVerdict?.status)
                policy.observe(call.name, record)
                GmailIntentExecution.finishInsight(proposal, record,
                    org.ecangi.agent.iaaa.composio.GmailEnding(observations, provider, question, round, envelopeMode),
                    deviceTime.zone)?.let { return it }
                org.ecangi.agent.iaaa.composio.GmailReadSummary.finish(record, observations, provider, question,
                    deviceTime.zone, round, envelopeMode)?.let { return it }
                GmailIntentExecution.finishAfter(proposal, record,
                    org.ecangi.agent.iaaa.composio.GmailEnding(observations, provider, question, round,
                        envelopeMode))?.let { return it }
                if (call.name == "screen_tap" && ScreenTap.isUnverified(record.output)) tapOutcomeUnknown = true
                if (call.name == requireTool && record.success) requiredSucceeded = true
                if (requireTool == null && envelopeMode && scope != EvidenceScope.SUPPLIED)
                    org.ecangi.agent.iaaa.research.DeepResearchEntry.onCall(record, call, provider, activeTools(),
                        question,
                        maxTotalToolCalls - totalToolCalls) { request ->
                        executeOne(request, policy).also {
                            if (!it.success) org.ecangi.agent.iaaa.diag.Diagnostics.toolFailed(it.name, it.output,
                                boundAuditId)
                            journal?.finished(it.id, it.name, it.transportSuccess, it.output); policy.observe(it.name,
                                it)
                        }
                    }?.let { deep -> observations += deep.toolResults; return deep.copy(modelRounds = deep.modelRounds + round) }
                messages.put(JSONObject().put("role", "tool").put("tool_call_id", call.id)
                    .put("content", JSONObject().put("success", record.success)
                        .put("output", ReturnedToolResult.modelOutput(record)).toString()))
            }
        }
        return finishAtLimit(messages, observations, maxRounds, "Research reached its tool-round limit", prompt,
            requireTool == null || requiredSucceeded)
    }
    private suspend fun finishAtLimit(messages: JSONArray, observations: List<ToolExecutionRecord>, rounds: Int,
        reason: String, prompt: String, requiredSatisfied: Boolean): AgentAnswer =
        CoreEndings.atLimit(provider, permissions, messages, observations, rounds, reason, prompt, requiredSatisfied)
    private suspend fun finishLanguage(messages: JSONArray, prompt: String, text: String,
        observations: List<ToolExecutionRecord>, rounds: Int): AgentAnswer {
        val kept = try { EnvelopeReplyGuard.finalize(provider, messages, ActionPolicy.userQuestion(prompt), text,
            failClosed = true) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (e is ProviderFailure.Unavailable) throw e; return ProviderFailure.answer(prompt,
                rounds + 1) }
        return AgentAnswer(kept.text, observations.toList(), rounds + kept.extraRounds)
    }
    private suspend fun executeOne(call: NativeToolCall, policy: RunPolicy): ToolExecutionRecord {
        val registry = activeModules()
        val owner = registry?.ownerOfTool(call.name)
        val journal = coroutineContext[LiveExecutionJournal]
        val record = try { TraceRuntime.dispatch(call,
            activeTools()[call.name]?.definition?.parameters) { started -> executeAuthorizedTool(call, policy, journal, started) } } catch (e: CancellationException) {
            journal?.cancelled(call.id, call.name); throw e
        }
        if (owner != null) registry.recordToolAction(owner, record.success,
            denied = record.output in setOf("FORBIDDEN", "UNKNOWN_TOOL", "MODULE_DISABLED",
                "APPROVAL_REQUIRED_OR_DENIED", "DENIED_BY_OWNER", "FINANCIAL_ACTIONS_DISABLED", "APPROVAL_PREVIEW_TOO_LARGE", ActionPolicy.URL_NOT_ALLOWED) || org.ecangi.agent.iaaa.governance.ActionGate.isRefusal(record.output))
        return record
    }
    private suspend fun observedApproval(call: NativeToolCall, args: JSONObject,
        journal: LiveExecutionJournal?): String? {
        journal?.waitingApproval(call.id, call.name); return TraceRuntime.approval(authorization.refusalCode(call,
            args))
    }
    private suspend fun executeAuthorizedTool(call: NativeToolCall, policy: RunPolicy, journal: LiveExecutionJournal?,
        started: () -> Unit): ToolExecutionRecord {
        val permission = permissionFor(call.name)
        if (!ActionGate.auditAllows(coroutineContext, boundAuditId, call.name, permission,
            org.ecangi.agent.iaaa.screen.ScreenPolicy.stopped.get()))
            return ToolExecutionRecord(call.id, call.name, false, SelfCheckBoundary.BLOCKED)
        val tool = activeTools()[call.name]
            ?: return ToolExecutionRecord(call.id, call.name, false, "UNKNOWN_TOOL")
        if (permission == ToolPermission.FORBIDDEN)
            return ToolExecutionRecord(call.id, call.name, false, "FORBIDDEN")
        val args = try { JSONObject(call.arguments) }
                   catch (_: Exception) { return ToolExecutionRecord(call.id, call.name, false,
                       "INVALID_ARGUMENT_JSON") }
        when (val gate = policy.gate(call.name, permission == ToolPermission.APPROVAL_REQUIRED, args,
            coroutineContext[org.ecangi.agent.iaaa.phone.PhoneIntents.UnattendedKey] != null)) { null -> Unit
            RunPolicy.ASK -> observedApproval(call, args, journal)?.let { return ToolExecutionRecord(call.id, call.name,
                false, it) }; else -> return ToolExecutionRecord(call.id, call.name, false, gate) }
        // After reading private material, a derived address or search query could carry that data out.
        if (policy.urlNeedsApproval(call.name, args) || policy.searchNeedsApproval(call.name, args)) {
            if (coroutineContext[SelfCheckBoundary.Key] != null) return ToolExecutionRecord(call.id, call.name, false,
                SelfCheckBoundary.BLOCKED)
            observedApproval(call,
                if (call.name == "web_search" && args.length() == 2 && args.opt("purpose") == "counter")
                JSONObject().put("query", args.opt("query")) else args, journal)?.let {
                return ToolExecutionRecord(call.id, call.name, false,
                    if (call.name == "read_web_page" && (it == "APPROVAL_REQUIRED_OR_DENIED" ||
                        it == "DENIED_BY_OWNER")) ActionPolicy.URL_NOT_ALLOWED else it) }
            if (call.name == "web_search") policy.searchApproved = true   // one «نفّذ» covers this request's searches
        }
        return try {
            if (activeTools()[call.name] !== tool || permissionFor(call.name) == ToolPermission.FORBIDDEN)
                return ToolExecutionRecord(call.id, call.name, false, "MODULE_DISABLED")
            if (!ActionGate.auditAllows(coroutineContext, boundAuditId, call.name, permission,
                org.ecangi.agent.iaaa.screen.ScreenPolicy.stopped.get())) return ToolExecutionRecord(call.id, call.name, false, SelfCheckBoundary.BLOCKED)
            journal?.started(call.id, call.name, args); started(); val output = tool.execute(args)
            ReturnedToolResult.record(call, output)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val code = "TOOL_FAILED:${e.javaClass.simpleName}"
            ToolExecutionRecord(call.id, call.name, false, code)
        }
    }
}
internal const val RESEARCH_WITHOUT_READING = "Your answer is marked research but nothing was read in this request: it requires research or a chat answer. " +
    "About his LAST message only: if it needs current facts, call web_search and read_web_page for THAT message now; " +
    "otherwise answer it in chat mode. Never research an earlier topic. Never mention this instruction to the owner."
