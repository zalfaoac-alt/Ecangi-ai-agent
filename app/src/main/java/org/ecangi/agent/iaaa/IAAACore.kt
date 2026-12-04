package org.ecangi.agent.iaaa

import kotlinx.coroutines.CancellationException
import org.ecangi.agent.iaaa.execution.StepVerifier
import org.json.JSONArray
import org.json.JSONObject
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.cite.AnswerEnvelopeParser
import org.ecangi.agent.iaaa.cite.ChatPrompts
import org.ecangi.agent.iaaa.cite.EvidenceScope
import org.ecangi.agent.iaaa.cite.ResearchNeed
/** New internal protocol. Does not depend on legacy ChatTransport or swarm classes. */
data class NativeToolCall(val id: String, val name: String, val arguments: String)
data class ModelTurn(val content: String?, val toolCalls: List<NativeToolCall> = emptyList(),
                     val reasoningContent: String? = null, val finishReason: String? = null)
data class ToolDefinition(val name: String, val description: String, val parameters: JSONObject)
data class AgentAnswer(val text: String, val toolResults: List<ToolExecutionRecord>, val modelRounds: Int, val providerFailure: ProviderErrors.Failure? = null)
data class ToolExecutionRecord(val id: String, val name: String, val success: Boolean, val output: String)

interface LLMProvider {
    suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn
}

interface NativeTool {
    val definition: ToolDefinition
    /** A tool implementation must validate its own argument schema and inputs. */
    suspend fun execute(arguments: JSONObject): String
}
enum class ToolPermission { READ_ONLY, APPROVAL_REQUIRED, FORBIDDEN }

/** The adapter must be backed by the existing SovereignApprovalGate before enabling writes. */
interface ToolAuthorization {
    suspend fun approved(call: NativeToolCall, arguments: JSONObject): Boolean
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
    /** W2: true when the answer before the revision round is better backed than the revised one. */
    private val preferOriginal: ((String, String, List<ToolExecutionRecord>) -> Boolean)? = null
) {
    private val registered = tools.associateBy { it.definition.name }
    private fun activeModules(): ModuleRegistry? = moduleRegistry ?: ModuleRegistry.activeOrNull()
    private fun activeTools(): Map<String, NativeTool> {
        // Core names always win; modules must not impersonate a built-in tool.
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
        require(prompt.isNotBlank())
        require(requireTool == null || (requireTool in activeTools() && permissionFor(requireTool) == ToolPermission.READ_ONLY))
        val question = ActionPolicy.userQuestion(prompt)
        val scope = if (envelopeMode && requireTool == null) EvidenceScope.resolve(question) else EvidenceScope.DEFAULT
        val messages = JSONArray(systemMessages.toString())
        val understanding = if (envelopeMode && requireTool == null) org.ecangi.agent.iaaa.understanding.RequestUnderstanding
            .cached(prompt) else null   // planned once per turn in ChatTurn, before the answer
        fun offered(name: String) = !(ActionPolicy.ownerForbidsPersistence(question) && name in setOf("remember", "forget", "save_to_file", "create_document")) && org.ecangi.agent.iaaa.understanding.RequestUnderstanding.toolOffered(understanding, name) && scope.permits(name) && !(name in org.ecangi.agent.iaaa.cognitive.MemoryTurn.WRITE_TOOLS && org.ecangi.agent.iaaa.cognitive.MemoryTurn.readOnly(question))   // T4/CH17: no memory writes offered on a recall turn
        org.ecangi.agent.iaaa.understanding.RequestUnderstanding.addHint(understanding, messages, activeTools().keys.filter { offered(it) && permissionFor(it) != ToolPermission.FORBIDDEN }.toSet())
        if (scope == EvidenceScope.SUPPLIED) messages.put(JSONObject().put("role", "system")
            .put("content", EvidenceScope.SUPPLIED_INSTRUCTION))
        context.takeLast(10).forEach { (role, content) ->
            require(role == "user" || role == "assistant")
            messages.put(JSONObject().put("role", role).put("content", content.take(4000)))
        }
        messages.put(JSONObject().put("role", "user").put("content", prompt))
        val observations = mutableListOf<ToolExecutionRecord>()
        val policy = RunPolicy(prompt) { org.ecangi.agent.iaaa.understanding.RequestUnderstanding.planAllows(understanding, it) }
        val route = org.ecangi.agent.iaaa.understanding.RequestUnderstanding.route(understanding, question, prompt, org.ecangi.agent.iaaa.understanding.RequestUnderstanding.previousWasResearch(context), scope)
        val seenCallIds = mutableSetOf<String>()
        val seenReadCalls = mutableSetOf<String>()
        var totalToolCalls = 0
        var requiredSucceeded = false
        var researchCorrectionSent = false
        var requireResearchNextRound = false
        var memoryCorrectionSent = false
        var revisionSent = false
        var beforeRevision: String? = null
        for (round in 1..maxRounds) {
            val definitions = JSONArray()
            activeTools().values.filter { offered(it.definition.name) && permissionFor(it.definition.name) != ToolPermission.FORBIDDEN }
                .forEach { tool ->
                    definitions.put(JSONObject().put("type", "function").put("function", JSONObject()
                        .put("name", tool.definition.name).put("description", tool.definition.description)
                        .put("parameters", tool.definition.parameters)))
                }
            val choice = if (requireResearchNextRound || (requireTool != null && !requiredSucceeded)) "required" else "auto"
            requireResearchNextRound = false
            val reply = try {
                ModelTransportRetry.complete(provider, messages, definitions, choice)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (observations.isEmpty() && ProviderErrors.isCredential(e)) throw e
                return ProviderFailure.from(e, prompt, round).copy(toolResults = observations.toList())
            }
            if (reply.finishReason == "length") {
                if (requireTool != null && !requiredSucceeded)
                    throw IllegalStateException("Required tool was not executed: $requireTool")
                val shorter = JSONArray(messages.toString()).put(JSONObject().put("role", "user")
                    .put("content", if (envelopeMode) ChatPrompts.truncatedRetry() else IAAAPrompts.truncatedReply()))
                val revision = try { provider.complete(shorter, JSONArray(), "none") }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { return ProviderFailure.from(e, prompt, round + 1).copy(toolResults = observations.toList()) }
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
                if (text.isEmpty()) return ProviderFailure.answer(prompt, round, ProviderFailure.Kind.EMPTY).copy(toolResults = observations.toList())
                if (envelopeMode && !AnswerEnvelopeParser.isLegacyClaimsArray(text)) {
                    if (!memoryCorrectionSent && round < maxRounds && offered("remember") && ActionPolicy.asksToRemember(question) &&
                        observations.none { it.name == "remember" }) {
                        memoryCorrectionSent = true
                        messages.put(JSONObject().put("role", "assistant").put("content", text))
                        messages.put(JSONObject().put("role", "user").put("content", "Call remember now with the fact the owner asked you to keep."))
                        continue
                    }
                    val parsed = AnswerEnvelopeParser.parse(text)
                    if (!researchCorrectionSent && observations.isEmpty() && round < maxRounds &&
                        route in setOf(ResearchNeed.Route.RESEARCH_STRONG, ResearchNeed.Route.RESEARCH_WEAK)) {
                        researchCorrectionSent = true
                        requireResearchNextRound = route == ResearchNeed.Route.RESEARCH_STRONG
                        messages.put(JSONObject().put("role", "assistant").put("content", text))
                        messages.put(JSONObject().put("role", "user").put("content",
                            if (route == ResearchNeed.Route.RESEARCH_WEAK)
                                "Research now with web_search and read_web_page; if the request has no clear subject, ask ONE short clarification question instead."
                            else "This factual request requires research. Use web_search and read_web_page now; " +
                                "return sourced research in the original question's language. Do not invent evidence."))
                        continue
                    }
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
                    val kept = beforeRevision?.takeIf { preferOriginal?.invoke(it, text, observations.toList()) == true }
                    return finishLanguage(messages, prompt, kept ?: text, observations, round)
                }
                val verification = AnswerSourceFlow()
                val sources = verification.sessionSources(observations)
                // Old non-JSON tool clients are unchanged; research/JSON answers are verified.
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
                    } catch (_: Exception) {
                        throw ProviderFailure.Exception()
                    }
                    if (revision.finishReason == "length") AnswerSourceFlow.RESPONSE_TRUNCATED_MARKER
                    else if (revision.toolCalls.isNotEmpty()) "" else revision.content?.trim().orEmpty()
                }) } catch (_: ProviderFailure.Exception) { return ProviderFailure.answer(prompt, round + 1).copy(toolResults = observations.toList()) }
                return AgentAnswer(checked.raw, observations.toList(),
                    round + checked.retries)
            }
            if (reply.toolCalls.size > maxCallsPerRound || totalToolCalls + reply.toolCalls.size > maxTotalToolCalls)
                return finishAtLimit(messages, observations, round, "Research reached its safe tool-call budget", prompt, requireTool == null || requiredSucceeded)
            val assistant = JSONObject().put("role", "assistant")
                .put("content", reply.content ?: JSONObject.NULL)
                .put("tool_calls", JSONArray().also { array ->
                    reply.toolCalls.forEach { call ->
                        array.put(JSONObject().put("id", call.id).put("type", "function")
                            .put("function", JSONObject().put("name", call.name).put("arguments", call.arguments)))
                    }
                })
            // Preserve DeepSeek thinking-mode protocol state within the current tool cycle.
            if (reply.reasoningContent != null) assistant.put("reasoning_content", reply.reasoningContent)
            messages.put(assistant)
            for (call in reply.toolCalls) {
                check(call.id.isNotBlank() && seenCallIds.add(call.id)) { "Missing or duplicate tool_call id" }
                val record = when {
                    !offered(call.name) -> ToolExecutionRecord(call.id, call.name, false, "OUTSIDE_EVIDENCE_SCOPE")
                    (permissionFor(call.name) == ToolPermission.READ_ONLY || call.name in ActionPolicy.REPEATABLE_WRITES_BLOCKED) && !seenReadCalls.add(call.name + ":" + call.arguments) ->
                        ToolExecutionRecord(call.id, call.name, false, "DUPLICATE_READ_CALL")
                    else -> executeOne(call, policy)
                }
                totalToolCalls++
                observations.add(record)
                policy.observe(call.name, record)
                if (call.name == requireTool && StepVerifier.succeeded(StepVerifier.verify(call.name, record.success, record.output))) requiredSucceeded = true
                val outputLimit = if (call.name == "read_web_page") 64_000 else 8_000
                messages.put(JSONObject().put("role", "tool").put("tool_call_id", call.id)
                    .put("content", JSONObject().put("success", record.success)
                        .put("output", ToolLimitEnding.forModel(call.name, record.output, outputLimit, question)).toString()))
            }
        }
        return finishAtLimit(messages, observations, maxRounds, "Research reached its tool-round limit", prompt, requireTool == null || requiredSucceeded)
    }
    private suspend fun finishAtLimit(
        messages: JSONArray, observations: List<ToolExecutionRecord>, rounds: Int,
        reason: String, prompt: String, requiredSatisfied: Boolean
    ): AgentAnswer {
        if (prompt.startsWith("User question: ")) return ProviderFailure.answer(prompt, rounds, ProviderFailure.Kind.INCOMPLETE)
        val finalMessages = JSONArray(messages.toString()).put(JSONObject().put("role", "user")
            .put("content", ToolLimitEnding.FINAL_INSTRUCTION))
        val reply = try { provider.complete(finalMessages, JSONArray(), "none") }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
        val text = reply?.content?.trim().orEmpty()
        if (requiredSatisfied && reply != null && reply.finishReason != "length" &&
            reply.toolCalls.isEmpty() && text.isNotEmpty()) {
            val kept = try {
                val repaired = EnvelopeReplyGuard.finalize(provider, finalMessages, ActionPolicy.userQuestion(prompt), text, failClosed = true)
                AgentAnswer(repaired.text, observations.toList(), rounds + 1 + repaired.extraRounds)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                return ToolLimitEnding.partialAnswer(observations, rounds + 2, reason, permissions,
                    ToolLimitEnding.languageOf(ActionPolicy.userQuestion(prompt)))
            }
            if (AnswerEnvelopeParser.parse(kept.text) is AnswerEnvelopeParser.Parsed.Ok) return kept
            return ToolLimitEnding.partialAnswer(observations, kept.modelRounds, reason, permissions,
                ToolLimitEnding.languageOf(ActionPolicy.userQuestion(prompt)))
        }
        return ToolLimitEnding.partialAnswer(observations, rounds + 1, reason, permissions,
            ToolLimitEnding.languageOf(ActionPolicy.userQuestion(prompt)))
    }
    private suspend fun finishLanguage(messages: JSONArray, prompt: String, text: String,
        observations: List<ToolExecutionRecord>, rounds: Int): AgentAnswer {
        val kept = try { EnvelopeReplyGuard.finalize(provider, messages, ActionPolicy.userQuestion(prompt), text, failClosed = true) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { return ProviderFailure.from(e, prompt, rounds + 1).copy(toolResults = observations.toList()) }
        return AgentAnswer(kept.text, observations.toList(), rounds + kept.extraRounds)
    }
    private suspend fun executeOne(call: NativeToolCall, policy: RunPolicy): ToolExecutionRecord {
        val registry = activeModules()
        val owner = registry?.ownerOfTool(call.name)
        val record = executeAuthorizedTool(call, policy)
        if (owner != null) registry.recordToolAction(owner, StepVerifier.succeeded(StepVerifier.verify(call.name, record.success, record.output)),
            denied = record.output in setOf("FORBIDDEN", "UNKNOWN_TOOL", "MODULE_DISABLED",
                "APPROVAL_REQUIRED_OR_DENIED", ActionPolicy.URL_NOT_ALLOWED) || org.ecangi.agent.iaaa.governance.ActionGate.isRefusal(record.output))
        return record
    }
    private suspend fun executeAuthorizedTool(call: NativeToolCall, policy: RunPolicy): ToolExecutionRecord {
        val tool = activeTools()[call.name]
            ?: return ToolExecutionRecord(call.id, call.name, false, "UNKNOWN_TOOL")
        val permission = permissionFor(call.name)
        if (permission == ToolPermission.FORBIDDEN)
            return ToolExecutionRecord(call.id, call.name, false, "FORBIDDEN")
        val args = try { JSONObject(call.arguments) }
                   catch (_: Exception) { return ToolExecutionRecord(call.id, call.name, false, "INVALID_ARGUMENT_JSON") }
        if (permission == ToolPermission.APPROVAL_REQUIRED && !policy.autoApproves(call.name) &&
            !authorization.approved(call, args))
            return ToolExecutionRecord(call.id, call.name, false, "APPROVAL_REQUIRED_OR_DENIED")
        // A page URL the owner did not write and search did not return could carry private data out.
        if (policy.urlNeedsApproval(call.name, args) && !authorization.approved(call, args))
            return ToolExecutionRecord(call.id, call.name, false, ActionPolicy.URL_NOT_ALLOWED)
        return try {
            if (activeTools()[call.name] !== tool || permissionFor(call.name) == ToolPermission.FORBIDDEN)
                return ToolExecutionRecord(call.id, call.name, false, "MODULE_DISABLED")
            if (call.name == "read_document") org.ecangi.agent.iaaa.tools.capDocumentWindow(args)
            ToolExecutionRecord(call.id, call.name, true, tool.execute(args))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ToolExecutionRecord(call.id, call.name, false, "TOOL_FAILED:${e.javaClass.simpleName}")
        }
    }
}
