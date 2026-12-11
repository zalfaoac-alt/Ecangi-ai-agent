package org.ecangi.agent.cleanv2

import android.content.Context
import org.ecangi.agent.GroqKeyStore
import java.io.File
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.*
import org.ecangi.agent.iaaa.cite.AnswerEnvelopeParser
import org.ecangi.agent.iaaa.cite.CapabilityManifest
import org.ecangi.agent.iaaa.cite.ChatAnswerAssembler
import org.ecangi.agent.iaaa.cite.ChatPrompts
import org.ecangi.agent.iaaa.selfimprove.FailureLog
import org.ecangi.agent.iaaa.selfimprove.SelfObservation
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.ecangi.agent.iaaa.cite.AnswerVerification.assemble
import org.ecangi.agent.iaaa.cite.ReplyFollowUp
import org.ecangi.agent.iaaa.cite.VerificationCodec
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.screen.*
import org.ecangi.agent.iaaa.tools.*
import org.json.JSONArray
import org.json.JSONObject

/** One chat turn: tools, capability-aware system prompt, the model run, and how the reply is shown. */
object ChatTurn {
    /** Stored for old-format checked answers; VerificationCodec cannot read it, so labels never vanish. */
    const val LEGACY_VERIFICATION = "legacy-lines"

    data class Reply(
        val message: ChatMessage,
        val lines: List<AnswerSourceFlow.Line>?,
        val cited: CitedAnswerVerifier.Result?
    )

    fun systemMessages(tools: List<Pair<String, String>>, modules: List<String>,
                       today: String, zone: String): JSONArray =
        JSONArray().put(JSONObject().put("role", "system")
            .put("content", ChatPrompts.system(CapabilityManifest.build(tools, modules), today, zone)))

    /** Historical evidence is context only, never a current-request citation. */
    internal fun historyContext(previous: List<ChatMessage>, sourceUrls: Map<String, String>): List<Pair<String, String>> =
        previous.filterNot { it.role == "assistant" && it.localConnectorResult }.map { message ->
            if (message.role != "assistant") message.role to message.content
            else {
                val date = java.time.Instant.ofEpochMilli(message.timestamp)
                    .atZone(java.time.ZoneOffset.UTC).toLocalDate()
                val verified = VerificationCodec.decode(message.verification)
                val supportedMarkers = verified?.segments.orEmpty()
                    .filter { it.status == CitedAnswerVerifier.Status.SUPPORTED }
                    .flatMap { it.markers }.toSet()
                val evidence = JSONArray()
                verified?.validCitations?.values.orEmpty().filter { it.n in supportedMarkers }.forEach { citation ->
                    val url = sourceUrls[citation.sourceId]
                    val quote = citation.quote
                    if (!url.isNullOrBlank() && !quote.isNullOrBlank())
                        evidence.put(JSONObject().put("url", url).put("quote", quote))
                }
                val metadata = JSONObject().put("date_utc", date.toString())
                    .put("mode", verified?.mode?.name?.lowercase(java.util.Locale.ROOT) ?: "unknown")
                    .put("historical_verified_sources", evidence)
                    .put("note", "Historical context only; re-read sources for current claims.")
                message.role to (metadata.toString() + "\n" + message.content)
            }
        }

    /** One request; the owner's floating Stop cancels it wherever it is. */
    suspend fun run(
        context: Context, memory: SovereignMemory, approvals: ToolAuthorization, prompt: String,
        previous: List<ChatMessage>, turn: String = org.ecangi.agent.iaaa.cite.AssessmentTurns.newId(),
        prepare: suspend () -> String = { prompt }
    ): AgentAnswer {
        ScreenPolicy.attach(context)
        return ScreenPolicy.stoppable {
            val owner = org.ecangi.agent.iaaa.phone.PhoneIntents.Owner(
                ActionPolicy.userQuestion(prompt), previous.lastOrNull { it.role == "user" }?.content.orEmpty())
            val ownerScope = if (approvals is SessionToolApproval) owner + org.ecangi.agent.iaaa.photos.PhotoVisionApproval(approvals) else owner
            kotlinx.coroutines.withContext(ownerScope + org.ecangi.agent.iaaa.cite.SemanticSupport.turnElement(turn)) {
                val prepared = prepare()
                runTurn(context, memory, approvals, prepared, previous).copy(turn = turn).also {
                    if (!ScreenPolicy.stopped.get() && kotlin.coroutines.coroutineContext[TemporaryChat.Key] == null &&
                        it.toolResults.none { record -> record.localConnectorSummary != null })
                        org.ecangi.agent.iaaa.deepmemory.DeepMemory.afterTurn(context, prepared, previous, it)
                }
            }
        }
    }

    private suspend fun runTurn(context: Context, memory: SovereignMemory, approvals: ToolAuthorization, prompt: String, previous: List<ChatMessage>): AgentAnswer {
        val question = ActionPolicy.userQuestion(prompt)
        if (!prompt.startsWith("User question: "))
            savedProvenance(question, previous)?.let { return it }
        val arithmetic = ArithmeticNativeTool()
        val web = WebSearchNativeTool(tavilyKey = { GroqKeyStore(context, "tavily").read() })
        val temporary = kotlin.coroutines.coroutineContext[TemporaryChat.Key] != null
        val ledger = if (temporary) TemporaryChat.ledger(context) else SourceLedger(context.filesDir)
        val readWeb = ModelProviderFactory.createReadWebTool(ledger)
        val clock = ClockNativeTool()
        val individual = listOf(arithmetic, web, readWeb, org.ecangi.agent.iaaa.cognitive.DeepThinking.Tool())
        val tools = if (temporary) (individual + clock).filter { TemporaryChat.permitsTool(it.definition.name) }
            else individual + listOf(ReadFileNativeTool(context), SaveToFileNativeTool(context), RememberNativeTool(memory), org.ecangi.agent.iaaa.cognitive.PersonalGraph.Tool(context, memory), org.ecangi.agent.iaaa.cognitive.Lessons.Tool(memory),
                RecallNativeTool(memory, retrieve = { q -> org.ecangi.agent.iaaa.deepmemory.MemorySearch.retrieve(context, memory, q) }), ForgetNativeTool(memory), FilePickerHelper.documentTool(context), clock)
        val registry = if (temporary) null else ModuleRegistry.forApp(context)
        val base = systemMessages(
            (tools + registry?.enabledTools().orEmpty().map { it.tool }).map { it.definition.name to it.definition.description },
            registry?.rows?.value.orEmpty().filter { it.enabled }.map { it.name },
            java.time.LocalDate.now().toString(), java.time.ZoneId.systemDefault().id)
        val system = if (temporary) org.ecangi.agent.iaaa.cognitive.TurnBrief.attach(question, emptyList(), base)
            else org.ecangi.agent.iaaa.cognitive.TurnBrief.attach(question, org.ecangi.agent.iaaa.deepmemory.DeepMemory.confirmed(context),
                org.ecangi.agent.iaaa.cognitive.Situation.attach(context, memory, org.ecangi.agent.iaaa.deepmemory.DeepMemory.add(context, memory, prompt, previous, base)))
        val provider = ModelProviderFactory.create(context)
        val improvementLog = FailureLog(File(context.filesDir, "improvement_log.json")).takeIf { kotlin.coroutines.coroutineContext[TemporaryChat.Key] == null }
        val connector = registry?.enabledTools()?.any { it.moduleId == org.ecangi.agent.iaaa.composio.ComposioModule.ID } == true
        val connected = if (connector) {
            val keys = org.ecangi.agent.iaaa.composio.ComposioKey(context)
            val config = android.content.res.Configuration(context.resources.configuration).apply {
                setLocale(java.util.Locale.forLanguageTag(ToolLimitEnding.languageOf(question)))
            }
            org.ecangi.agent.iaaa.composio.ConnectedTurn(
                loadActive = { kotlinx.coroutines.runInterruptible(kotlinx.coroutines.Dispatchers.IO) {
                    keys.client().toolkits().filter { it.enabled && it.connected && !it.noAuth }.mapTo(linkedSetOf()) { it.slug }
                } }, previous = previous.lastOrNull { it.gmailRefs != null }?.gmailRefs.orEmpty(),
                unreadLabel = context.createConfigurationContext(config).getString(org.ecangi.agent.R.string.gmail_unread_marker), priorQuestion = previous.lastOrNull { it.role == "user" }?.content.orEmpty())
        } else kotlin.coroutines.EmptyCoroutineContext
        val answer = try { kotlinx.coroutines.withContext(connected) { NativeToolOrchestrator(
            provider,
            tools,
            mapOf(
                arithmetic.definition.name to ToolPermission.READ_ONLY, org.ecangi.agent.iaaa.cognitive.DeepThinking.NAME to ToolPermission.READ_ONLY, "connect_dots" to ToolPermission.READ_ONLY, org.ecangi.agent.iaaa.cognitive.Lessons.NAME to ToolPermission.APPROVAL_REQUIRED,
                web.definition.name to ToolPermission.READ_ONLY,
                "read_saved_file" to ToolPermission.READ_ONLY,
                "save_to_file" to ToolPermission.APPROVAL_REQUIRED,
                // Writes lasting memory: asks the owner unless his own question asked to remember (RunPolicy).
                "remember" to ToolPermission.APPROVAL_REQUIRED,
                "recall" to ToolPermission.READ_ONLY,
                "forget" to ToolPermission.APPROVAL_REQUIRED,
                "read_document" to ToolPermission.READ_ONLY,
                clock.definition.name to ToolPermission.READ_ONLY,
                readWeb.definition.name to ToolPermission.READ_ONLY
            ),
            approvals,
            reviewer = reviewerFor(provider, ActionPolicy.userQuestion(prompt)),
            preferOriginal = ::preferOriginal,
            allowModules = !temporary
        ).run(prompt, historyContext(if (PhoneCommand.isCommand(question)) emptyList() else previous, runCatching { ledger.list().associate { it.sourceId to it.url } }.getOrDefault(emptyMap())), systemMessages = system, envelopeMode = true) }
        } catch (e: Exception) {
            if (e !is kotlinx.coroutines.CancellationException) SelfObservation.observeError(improvementLog, question, e)
            throw e
        }
        org.ecangi.agent.iaaa.cite.SemanticJudge.assessSafely(provider, answer.text, answer.toolResults)   // C5.4: verdicts reach reply()
        SelfObservation.observe(improvementLog, question, answer, observedResearchShare(answer, question, prompt.startsWith("User question: ")), prompt)
        ProviderFailure.unavailableOrNull(answer, prompt)?.let { throw it }
        return answer
    }
    internal fun savedProvenance(question: String, previous: List<ChatMessage>): AgentAnswer? =
        ReplyFollowUp.provenanceAnswer(question, previous.lastOrNull { it.role == "assistant" }?.verification)

    /** Detect missing evidence even if a direct factual request did not reach the search tools. */
    internal fun observedResearchShare(answer: AgentAnswer, question: String, hasAttachment: Boolean = false): Double? {
        // Owner's health report, Dec 11 2026: instructions and agenda questions were logged as failed research because a
        // word list "expected" research. Only an answer that actually researched is measured.
        if (hasAttachment || answer.toolResults.none { it.name == "web_search" || it.name == "read_web_page" }) return null
        return backedShare(answer.text, answer.toolResults, expectResearch = true)
    }

    /** Share of factual sentences backed by a quote or derived from quotes; null when nothing is checkable. */
    private fun backedShare(text: String, records: List<ToolExecutionRecord>, expectResearch: Boolean = false): Double? {
        val result = (assemble(text, records, AnswerSourceFlow().sessionSources(records), expectResearch)
            as? ChatAnswerAssembler.Outcome.Verified)?.result ?: return null
        if (result.factualCount == 0) return null
        return result.segments.count { it.status == CitedAnswerVerifier.Status.SUPPORTED ||
            it.status == CitedAnswerVerifier.Status.DERIVED }.toDouble() / result.factualCount
    }
    /** A revision that loses its evidence (or all its facts) never replaces a better-backed answer. */
    internal fun preferOriginal(original: String, revised: String, records: List<ToolExecutionRecord>): Boolean {
        val before = backedShare(original, records) ?: return false
        val after = backedShare(revised, records) ?: return true
        return before > after
    }
    /** W2: the revision names the pages actually read, so the model can cite them by their sourceId. */
    internal fun pagesRead(records: List<ToolExecutionRecord>): String {
        val pages = records.filter { it.name == "read_web_page" && it.success }.mapNotNull {
            runCatching { JSONObject(it.output) }.getOrNull()?.takeIf { o -> o.optBoolean("success", true) }
                ?.let { o -> o.optString("sourceId") to o.optString("url") }
        }.filter { it.first.isNotBlank() }.distinct().take(8)
        if (pages.isEmpty()) return ""
        return "\nPages read in this request (cite them with these sourceIds):\n" +
            pages.joinToString("\n") { "- sourceId ${it.first}: ${it.second}" }
    }
    /** The app's reviewer: citation revision, plus the independent critic for long research reports (R1). */
    fun reviewerFor(provider: LLMProvider, question: String): suspend (String, List<ToolExecutionRecord>) -> String? = { text, records ->
        org.ecangi.agent.iaaa.cite.SemanticJudge.assessSafely(provider, text, records)   // C5.4: revision sees what quotes do not state
        listOfNotNull(org.ecangi.agent.iaaa.cite.TranslationRequest.let { t -> if (t.isRequest(question) && t.target(question) != null) t.review(question, text) else review(text, records) },
            org.ecangi.agent.iaaa.cognitive.AnswerQuality.review(question, text))
            .takeIf { it.isNotEmpty() }?.joinToString("\n\n")
    }

    internal fun review(text: String, records: List<ToolExecutionRecord>): String? {
        val parsed = AnswerEnvelopeParser.parse(text) as? AnswerEnvelopeParser.Parsed.Ok
        val researchUsed = records.any { it.name == "web_search" || it.name == "read_web_page" }
        val sources = AnswerSourceFlow().sessionSources(records)
        if (researchUsed && parsed != null && parsed.envelope.citations.isEmpty()) {
            if (sources.values.none { it.isNotBlank() }) {
                return "No readable source text was obtained. Do not invent citations or treat search snippets as evidence. " +
                    "State what could not be verified and keep supported tool results separate. Answer with the same JSON envelope."
            }
            return "Research tools were used. Revise the answer in research mode with inline citations and verbatim quotes from pages read. Do not invent evidence; state what could not be verified. Answer with the same JSON envelope." +
                pagesRead(records)
        }
        val outcome = assemble(text, records, sources)
        return if (outcome is ChatAnswerAssembler.Outcome.Verified)
            RevisionRound.request(outcome.result)?.plus(pagesRead(records)) else null
    }

    internal fun recoverAnswer(raw: String): String? {
        val start = Regex(""""answer"\s*:\s*"""").find(raw)?.range?.last?.plus(1) ?: return null
        val out = StringBuilder()
        var i = start
        while (i < raw.length) {
            val c = raw[i++]
            if (c == '"') break
            if (c != '\\') { out.append(c); continue }
            if (i == raw.length) break
            when (val escaped = raw[i++]) {
                '"', '\\', '/' -> out.append(escaped)
                'n' -> out.append('\n')
                'r' -> out.append('\r')
                't' -> out.append('\t')
                'b' -> out.append('\b')
                'f' -> out.append('\u000c')
                'u' -> {
                    if (i + 4 > raw.length) break
                    val code = raw.substring(i, i + 4).toIntOrNull(16) ?: break
                    out.append(code.toChar())
                    i += 4
                }
                else -> out.append(escaped)
            }
        }
        return out.toString().takeIf { it.isNotBlank() }
    }

    /** Legacy JSON arrays keep the existing AnswerSourceFlow path; raw JSON is never shown. */
    fun reply(response: AgentAnswer, sourceFlow: AnswerSourceFlow, failedText: (String) -> String,
              question: String = "", ensureRunning: () -> Unit = {}): Reply {
        val guarded = ActionHonesty.attach(replyRaw(response, sourceFlow, failedText, question, ensureRunning),
            response.toolResults, question)
        val labelled = MemoryAnswerLabel.attach(guarded, response.toolResults, question)
        val rendered = labelled.copy(message = labelled.message.copy(achievedLevel = response.achievedLevel))
        val notice = response.researchEvidence?.let(org.ecangi.agent.iaaa.research.DeepResearchGate::notice).orEmpty()
        if (notice.isBlank()) return rendered
        fun prefix(body: String) = notice + body.takeIf { it.isNotBlank() }?.let { "\n\n$it" }.orEmpty()
        val cited = rendered.cited?.let { it.copy(answer = prefix(it.answer.ifBlank { it.plainText })) }
        val message = rendered.message.copy(content = prefix(rendered.message.content),
            verification = cited?.let(VerificationCodec::encode) ?: rendered.message.verification)
        return rendered.copy(message = message, cited = cited)
    }
    private fun replyRaw(response: AgentAnswer, sourceFlow: AnswerSourceFlow, failedText: (String) -> String,
                         question: String, ensureRunning: () -> Unit): Reply {
        val raw = response.text
        val parsed = AnswerEnvelopeParser.parse(raw)
        if (raw.isNotBlank() && raw != AnswerSourceFlow.RESPONSE_TRUNCATED_MARKER &&
            !AnswerEnvelopeParser.isLegacyClaimsArray(raw) && AnswerEnvelopeParser.looksLikeEnvelope(raw) &&
            parsed is AnswerEnvelopeParser.Parsed.Invalid) {
            val recovered = recoverAnswer(raw)
            val plain = recovered ?: raw.lineSequence().filterNot { it.trim().startsWith("```") }.joinToString("\n").trim()
            val safe = if (recovered == null)
                when (ToolLimitEnding.languageOf(question.ifBlank { raw })) {
                    "ar" -> "تعذّر استخراج الإجابة."
                    "fr" -> "Impossible de récupérer la réponse."
                    else -> "Unable to recover the answer."
                } else plain
            val display = safe.lineSequence().filterNot { it.trim().startsWith("```") }
                .joinToString("\n") { CitedAnswerVerifier.stripMarkers(it) }.trim()
            val label = when (ToolLimitEnding.languageOf(question.ifBlank { raw })) {
                "ar" -> "غير موثّق"
                "fr" -> "Non vérifié"
                else -> "Not verified"
            }
            val result = CitedAnswerVerifier.Result(CitedAnswerVerifier.Mode.CHAT,
                listOf(CitedAnswerVerifier.Segment(display, CitedAnswerVerifier.Status.UNVERIFIED,
                    emptyList(), parsed.reason)), emptyMap(), emptyMap(), display)
            return Reply(ChatMessage("assistant", display, verification = VerificationCodec.encode(result),
                rawReply = raw, unverifiedLabel = label), null, result)
        }
        val sources = sourceFlow.sessionSources(response.toolResults)
        return when (val outcome = assemble(response.text, response.toolResults, sources, turn = response.turn)) {
            is ChatAnswerAssembler.Outcome.Legacy -> {
                val examined = sourceFlow.verifyClaims(outcome.raw, sources, ensureRunning)
                // Legacy lines live only in screen memory; the marker shows "verification details unavailable" after a rebuild.
                Reply(ChatMessage("assistant", examined.displayText,
                    verification = if (examined.lines != null) LEGACY_VERIFICATION else null), examined.lines, null)
            }
            is ChatAnswerAssembler.Outcome.Verified ->
                Reply(ChatMessage("assistant", org.ecangi.agent.iaaa.cite.AnswerAnnotator.labelled(outcome.result, question),   // C5: labels kept
                    verification = VerificationCodec.encode(outcome.result)), null, outcome.result)
            is ChatAnswerAssembler.Outcome.Failed ->
                Reply(ChatMessage("assistant", failedText(outcome.code)), null, null)
        }
    }
}
