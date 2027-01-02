package org.ecangi.agent.iaaa
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.ecangi.agent.iaaa.modules.WorkLease
import org.ecangi.agent.iaaa.deepmemory.MemorySwitch
import org.ecangi.agent.iaaa.deepmemory.MemoryReplayFence
import org.json.JSONArray
import org.json.JSONObject
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.cite.*
import org.ecangi.agent.iaaa.mind.NothingNew
import org.ecangi.agent.iaaa.mind.OwnerRequest
import org.ecangi.agent.iaaa.screen.ScreenTap
import org.ecangi.agent.iaaa.live.LiveExecutionJournal
import kotlin.coroutines.coroutineContext
import org.ecangi.agent.iaaa.selfcheck.TraceRuntime
import org.ecangi.agent.iaaa.actions.ActionTrail
import org.ecangi.agent.iaaa.governance.ActionGate
import org.ecangi.agent.iaaa.execution.ExecutionPolicy
import org.ecangi.agent.iaaa.composio.GmailIntentExecution
import org.ecangi.agent.iaaa.orchestra.OrchestraTurn
import org.ecangi.agent.iaaa.provider.HandoffExecution
/** Work cancellation is independent of model-call limits and tool policy. */
internal suspend fun requireDispatchAuthority() {
    currentCoroutineContext().ensureActive()
    WorkLease.require()
}

class NativeToolOrchestrator(
    private val provider: LLMProvider,
    tools: List<NativeTool>,
    private val permissions: Map<String, ToolPermission>,
    private val authorization: ToolAuthorization = DenyAllAuthorizations(),
    private val maxRounds: Int = Int.MAX_VALUE,
    private val maxCallsPerRound: Int = Int.MAX_VALUE,
    private val maxTotalToolCalls: Int = Int.MAX_VALUE,
    private val moduleRegistry: ModuleRegistry? = null,
    private val reviewer: (suspend (String, List<ToolExecutionRecord>) -> String?)? = null,
    private val preferOriginal: ((String, String, List<ToolExecutionRecord>) -> Boolean)? = null,
    private val allowModules: Boolean = true,
    private val deviceClock: java.time.Clock? = null, private val boundAuditId: String? = null,
    private val cognitionCurrent: () -> Boolean = { true },
    private val researchHandoff: (suspend (String, String) -> AgentAnswer?)? = null
) {
    private val registered = tools.associateBy { it.definition.name }
    private val nativeDispatch = AuthorizedNativeDispatch(::activeTools, ::permissionFor, authorization, boundAuditId)
    private fun activeModules(): ModuleRegistry? = if (allowModules) moduleRegistry ?: ModuleRegistry.activeOrNull() else null
    private fun activeTools(): Map<String, NativeTool> = registered + activeModules()?.enabledTools().orEmpty()
        .filter { it.tool.definition.name !in registered }.associate { it.tool.definition.name to it.tool }
    private fun permissionFor(name: String): ToolPermission = permissions[name]
        ?: activeModules()?.enabledTools()?.firstOrNull { it.tool.definition.name == name }?.permission
        ?: ToolPermission.FORBIDDEN
    init {
        require(registered.size == tools.size) { "Duplicate tool names" }
        require(maxRounds > 0 && maxCallsPerRound > 0 && maxTotalToolCalls > 0)
        require(registered.keys.all { it in permissions }) { "Missing explicit tool permission" }
    }
    suspend fun run(prompt: String, context: List<Pair<String, String>> = emptyList(),
                    requireTool: String? = null,
                    systemMessages: JSONArray = IAAAPrompts.systemMessages(),
                    envelopeMode: Boolean = false): AgentAnswer {
        val observations = mutableListOf<ToolExecutionRecord>()
        val route = org.ecangi.agent.iaaa.cognitive.DeepThinking()
        val cognitionPermit = activeModules()?.let { registry ->
            org.ecangi.agent.iaaa.modules.ModulePermit.take(registry, org.ecangi.agent.iaaa.cognitionruntime.CognitionModule.ID)
        }
        val said = context.filter { it.first == "user" }.map { it.second } + ActionPolicy.userQuestion(prompt)
        val result = kotlinx.coroutines.withContext(route + OwnerRequest(said) + org.ecangi.agent.iaaa.mind.CompletionJudge.Best("read_web_page" in registered) +
            org.ecangi.agent.iaaa.composio.ComposioRun(authorization) + OrchestraTurn() + org.ecangi.agent.iaaa.screen.ScreenRun() +
            org.ecangi.agent.iaaa.cognitionruntime.CognitionTurn(provider,
                coroutineContext[org.ecangi.agent.iaaa.phone.PhoneIntents.Owner]?.text,
                coroutineContext[org.ecangi.agent.iaaa.cognitionruntime.ReasonTurnData]?.context
                    ?: org.ecangi.agent.iaaa.metacog.ReasonContext.EMPTY, { cognitionPermit?.holds() == true && cognitionCurrent() })) { runInternal(prompt, context, requireTool, systemMessages, envelopeMode, observations) }
        return CoreEndings.guarded(result.copy(achievedLevel = route.achieved,
            lastCallUsed = route.lastCallUsed || result.lastCallUsed), observations, ActionPolicy.userQuestion(prompt),
            envelopeMode, ::permissionFor)
    }
    private suspend fun runInternal(prompt: String, context: List<Pair<String, String>>,
                                    requireTool: String?, systemMessages: JSONArray, envelopeMode: Boolean,
                                    observations: MutableList<ToolExecutionRecord>): AgentAnswer {
        require(prompt.isNotBlank())
        require(requireTool == null || (requireTool in activeTools() &&
            permissionFor(requireTool) == ToolPermission.READ_ONLY))
        val question = ActionPolicy.userQuestion(prompt)
        val request = checkNotNull(coroutineContext[OwnerRequest])
        val memoryPermit = coroutineContext[MemorySwitch.Permit]
        val permits: (String) -> Boolean = { name ->
            MemorySwitch.permits(memoryPermit, name) && request.refusal(name) == null
        }
        val messages = JSONArray(systemMessages.toString())
        org.ecangi.agent.cleanv2.ChatFiles.reminded(context).forEach { (role, content) ->
            require(role == "user" || role == "assistant")
            messages.put(JSONObject().put("role", role).put("content", content))
        }
        val deviceTime = java.time.ZonedDateTime.now(deviceClock ?: java.time.Clock.systemDefaultZone())
            .truncatedTo(java.time.temporal.ChronoUnit.MINUTES)
        messages.put(JSONObject().put("role", "system").put("content", "Current device time: $deviceTime"))
        messages.put(JSONObject().put("role", "user").put("content", prompt))
        val journal = coroutineContext[LiveExecutionJournal]
        val policy = RunPolicy(prompt)
        val seenCallIds = mutableSetOf<String>()
        val seenReadCalls = mutableSetOf<String>()
        val circles = NothingNew()
        var totalToolCalls = 0
        var tapOutcomeUnknown = false
        var requiredSucceeded = false
        val correctionsSent = mutableSetOf<String>()
        var reviewedAt = -1
        var beforeRevision: String? = null
        for (round in 1..maxRounds) {
            val definitions = GmailIntentExecution.definitions(activeTools().values
                .filter { permits(it.definition.name) && permissionFor(it.definition.name) != ToolPermission.FORBIDDEN },
                requireTool == null && observations.isEmpty(), requireTool == null)
            val choice = if (requireTool != null && !requiredSucceeded) "required" else "auto"
            val reply = try {
                HandoffExecution.complete(provider, HandoffExecution.Request(messages, definitions, choice), observations, ::permissionFor)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (ProviderErrors.isCredential(e)) throw e
                return ProviderFailure.answer(prompt, round, observations = observations)
            }
            // A provider may have returned after its enclosing work was revoked.
            requireDispatchAuthority()
            if (reply.finishReason == "length") {
                check(requireTool == null || requiredSucceeded) { "Required tool was not executed: $requireTool" }
                val shorter = JSONArray(messages.toString()).put(JSONObject().put("role", "user")
                    .put("content", if (envelopeMode) ChatPrompts.truncatedRetry() else IAAAPrompts.truncatedReply()))
                val revision = try { provider.ask(shorter) }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        if (ProviderFailure.ends(e)) throw e
                        return ProviderFailure.gone(prompt, round, observations)
                    }
                val revised = revision.content?.trim().orEmpty()
                val safe = if (revision.finishReason == "length" || revision.toolCalls.isNotEmpty() ||
                    revised.isEmpty()) AnswerSourceFlow.RESPONSE_TRUNCATED_MARKER else revised
                return if (envelopeMode) finishLanguage(shorter, prompt, safe, observations, round + 1)
                else AgentAnswer(safe, observations.toList(), round + 1)
            }
            if (reply.toolCalls.isEmpty()) {
                check(requireTool == null || requiredSucceeded) { "Required tool was not executed: $requireTool" }
                val said = reply.content?.trim().orEmpty()
                if (said.isEmpty()) return ProviderFailure.empty(prompt, round, observations)
                val text = if (envelopeMode) EvidenceReader.settled(provider, said, observations) else said
                if (envelopeMode && !AnswerEnvelopeParser.isLegacyClaimsArray(text)) {
                    // Owner protocol: no word list routes; each contradiction with the records is corrected once.
                    val correction = if (round < maxRounds) TurnCorrections.next(text, question, observations,
                        activeTools().keys.filter(permits).toSet(), correctionsSent) else null
                    if (correction != null) { TraceRuntime.correction()
                        messages.put(JSONObject().put("role", "assistant").put("content", said))
                        messages.put(JSONObject().put("role", "user").put("content", correction))
                        continue
                    }
                    val parsed = AnswerEnvelopeParser.parse(text)
                    if (observations.size > reviewedAt && round < maxRounds && parsed is AnswerEnvelopeParser.Parsed.Ok) {
                        val revision = reviewer?.invoke(text, observations.toList())
                        if (revision != null) {
                            beforeRevision = text.takeIf { org.ecangi.agent.iaaa.mind.CompletionJudge.OPENING !in revision }
                            reviewedAt = if (beforeRevision == null) -1 else observations.size // again after new work, or a corrected gap
                            messages.put(JSONObject().put("role", "assistant").put("content", said))
                            messages.put(JSONObject().put("role", "user").put("content", revision))
                            continue
                        }
                    }
                    val kept = beforeRevision?.takeIf { preferOriginal?.invoke(it, text,
                        observations.toList()) == true }
                    return finishLanguage(messages, prompt, coroutineContext[org.ecangi.agent.iaaa.mind.CompletionJudge.Best]?.earlier ?: kept ?: text, observations, round)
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
                        provider.ask(corrected)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        throw if (ProviderFailure.ends(e)) e else ProviderFailure.Exception()
                    }
                    if (revision.finishReason == "length") AnswerSourceFlow.RESPONSE_TRUNCATED_MARKER
                    else if (revision.toolCalls.isNotEmpty()) "" else revision.content?.trim().orEmpty()
                }) } catch (_: ProviderFailure.Exception) { return ProviderFailure.gone(prompt, round, observations) }
                return AgentAnswer(checked.raw, observations.toList(),
                    round + checked.retries)
            }
            if (reply.toolCalls.size > maxCallsPerRound || reply.toolCalls.size > maxTotalToolCalls - totalToolCalls)
                return finishAtLimit(messages, observations, round, "Research reached its safe tool-call budget",
                    prompt, requireTool == null || requiredSucceeded)
            // A malformed batch is one invalid provider receipt, not permission to execute its first valid member.
            val roundIds = reply.toolCalls.map { it.id }
            check(roundIds.all { it.isNotBlank() && it !in seenCallIds } &&
                roundIds.toSet().size == roundIds.size) { "Missing or duplicate tool_call id" }
            seenCallIds.addAll(roundIds)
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
            coroutineContext[org.ecangi.agent.iaaa.mind.LimitsReading]?.before(request, reply.toolCalls)
            val together = ReadsTogether.run(ReadsTogether.of(reply.toolCalls, seenReadCalls, policy, permits)) { executeOne(it, policy) }
            for (proposal in reply.toolCalls) {
                val mapped = GmailIntentExecution.resolve(proposal, definitions, context, reply.toolCalls.size == 1,
                    observations); val call = mapped ?: proposal
                var routed = false; val rawRecord = when {
                    mapped == null -> ToolExecutionRecord(call.id, call.name, false, "INVALID_GMAIL_INTENT")
                    coroutineContext[org.ecangi.agent.iaaa.composio.ComposioRun]?.unresolved == true ->
                        ToolExecutionRecord(call.id, call.name, false, "OUTCOME_UNKNOWN_NO_RETRY")
                    !permits(call.name) -> ToolExecutionRecord(call.id, call.name, false,
                        if (MemorySwitch.permits(memoryPermit, call.name)) request.refusal(call.name).orEmpty() else MemorySwitch.REVOKED)
                    call.name == "screen_tap" && tapOutcomeUnknown ->
                        ToolExecutionRecord(call.id, call.name, false,
                            "TAP_PREVIOUS_OUTCOME_UNVERIFIED: Ask the owner to check the result; do not repeat the tap.")
                    permissionFor(call.name) == ToolPermission.READ_ONLY && !seenReadCalls.add(call.name + ":" +
                        call.arguments + cognitionReadDedupSuffix(call.name)) ->
                        ToolExecutionRecord(call.id, call.name, false, "DUPLICATE_READ_CALL")
                    else -> { routed = true; together[call.id] ?: executeOne(call, policy) }
                }; if (!routed) TraceRuntime.refused(call, rawRecord.output)
                if (!rawRecord.success) org.ecangi.agent.iaaa.diag.Diagnostics.toolFailed(call.name, rawRecord.output,
                    boundAuditId)
                val record = if (ExecutionOutcomeGuard.isAction(call.name, permissionFor(call.name))) {
                    val arguments = runCatching { JSONObject(call.arguments) }.getOrNull()
                    rawRecord.copy(actionVerdict = ExecutionOutcomeGuard.verdict(rawRecord, arguments))
                } else rawRecord
                totalToolCalls++
                observations.add(record.copy(asked = call.arguments)); request.saw(record); coroutineContext[MemoryReplayFence]?.observe(record); journal?.finished(call.id, call.name, record.transportSuccess, record.output,
                    record.actionVerdict?.status)
                policy.observe(call.name, record)
                circles.saw(call, record, permissionFor(call.name) == ToolPermission.READ_ONLY)
                val gmailEnding = org.ecangi.agent.iaaa.composio.GmailEnding(
                    observations, provider, question, round, envelopeMode)
                GmailIntentExecution.finishInsight(proposal, record, gmailEnding, deviceTime.zone)?.let { return it }
                org.ecangi.agent.iaaa.composio.GmailReadSummary.finish(record, gmailEnding, deviceTime.zone)?.let { return it }
                GmailIntentExecution.finishAfter(proposal, record, gmailEnding)?.let { return it }
                if (call.name == "screen_tap" && ScreenTap.isUnverified(record.output)) tapOutcomeUnknown = true
                if (call.name == requireTool && record.success) requiredSucceeded = true
                if (requireTool == null && envelopeMode && request.mayStudy())
                    org.ecangi.agent.iaaa.research.DeepResearchEntry.onCall(record, call, provider, activeTools(),
                        question,
                        maxTotalToolCalls - totalToolCalls,
                        org.ecangi.agent.iaaa.cognitive.Lessons.inSystem(
                            if (coroutineContext[MemoryReplayFence]?.initialAllowed() == false) JSONArray() else systemMessages),
                        researchHandoff.takeIf { observations.count { it.name != OwnerRequest.NAME } == 1 }) { request ->
                        executeOne(request, policy).also {
                            if (!it.success) org.ecangi.agent.iaaa.diag.Diagnostics.toolFailed(it.name, it.output,
                                boundAuditId)
                            journal?.finished(it.id, it.name, it.transportSuccess, it.output); policy.observe(it.name,
                                it)
                        }
                    }?.let { deep -> observations += deep.toolResults; return deep.copy(modelRounds = deep.modelRounds + round) }
                messages.put(JSONObject().put("role", "tool").put("tool_call_id", call.id)
                    .put("content", JSONObject().put("success", record.success)
                        .put("cite_as", if (envelopeMode) FreeAnswer.citeAs(record, observations) else null)
                        .put("output", ReturnedToolResult.modelOutput(record)).toString()))
            }
            if (circles.roundEnded()) return finishAtLimit(messages, observations, round, NothingNew.REASON, prompt,
                requireTool == null || requiredSucceeded)
        }
        return finishAtLimit(messages, observations, maxRounds, "Research reached its tool-round limit", prompt,
            requireTool == null || requiredSucceeded)
    }
    private suspend fun finishAtLimit(messages: JSONArray, observations: List<ToolExecutionRecord>, rounds: Int,
        reason: String, prompt: String, requiredSatisfied: Boolean): AgentAnswer =
        CoreEndings.atLimit(provider, permissions, messages, observations, rounds, reason, prompt, requiredSatisfied)
    private suspend fun finishLanguage(messages: JSONArray, prompt: String, text: String,
        observations: List<ToolExecutionRecord>, rounds: Int): AgentAnswer =
        CoreEndings.language(provider, messages, prompt, text, observations, rounds)
    private suspend fun executeOne(call: NativeToolCall, policy: RunPolicy): ToolExecutionRecord {
        requireDispatchAuthority()
        val registry = activeModules()
        val owner = registry?.ownerOfTool(call.name)
        val journal = coroutineContext[LiveExecutionJournal]
        val began = System.nanoTime()
        val record = try { ActionTrail.follow(call, permissionFor(call.name), boundAuditId) { TraceRuntime.dispatch(call,
            activeTools()[call.name]?.definition?.parameters) { started -> nativeDispatch.execute(call, policy, journal, started) } } } catch (e: CancellationException) {
            journal?.cancelled(call.id, call.name); throw e
        }
        if (owner != null) registry.recordToolAction(owner, record.success,
            denied = CoreEndings.refused(record.output))
        return OrchestraTurn.after(call, record, began)
    }
    private suspend fun cognitionReadDedupSuffix(name: String): String =
        if (name == org.ecangi.agent.iaaa.cognitionruntime.CognitionModule.DISCOVER)
            coroutineContext[org.ecangi.agent.iaaa.cognitionruntime.CognitionTurn]?.discoveryDedupSuffix().orEmpty()
        else ""
}
