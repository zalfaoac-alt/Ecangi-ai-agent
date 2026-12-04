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
import org.ecangi.agent.iaaa.cite.DeepAnalysis
import org.ecangi.agent.iaaa.research.DeepResearchEngine
import org.ecangi.agent.iaaa.research.ExaPages
import org.ecangi.agent.iaaa.selfimprove.FailureLog
import org.ecangi.agent.iaaa.selfimprove.SelfObservation
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.ecangi.agent.iaaa.cite.NumberTokens
import org.ecangi.agent.iaaa.cite.QuoteWidening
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
        previous.map { message ->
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
    suspend fun run(context: Context, memory: SovereignMemory, approvals: ToolAuthorization, prompt: String,
        previous: List<ChatMessage>): AgentAnswer = ScreenPolicy.stoppable { kotlinx.coroutines.withContext(org.ecangi.agent.iaaa.phone.PhoneIntents.Owner(ActionPolicy.userQuestion(prompt), previous.lastOrNull { it.role == "user" }?.content.orEmpty()) + org.ecangi.agent.iaaa.understanding.RequestUnderstanding.TurnScope(prompt)) {
            runTurn(context, memory, approvals, prompt, previous).also { answer -> org.ecangi.agent.iaaa.understanding.RequestUnderstanding.let { u -> if (answer.providerFailure == null && kotlin.coroutines.coroutineContext[TemporaryChat.Key] == null && u.allowsMemoryLearning(u.cached(prompt), ActionPolicy.userQuestion(prompt))) org.ecangi.agent.iaaa.deepmemory.DeepMemory.afterTurn(context, prompt, previous, answer) } } } }
    private suspend fun runTurn(context: Context, memory: SovereignMemory, approvals: ToolAuthorization, prompt: String, previous: List<ChatMessage>): AgentAnswer {
        val arithmetic = ArithmeticNativeTool()
        val web = WebSearchNativeTool(tavilyKey = { GroqKeyStore(context, "tavily").read() })
        val read = ReadFileNativeTool(context)
        val save = SaveToFileNativeTool(context)
        val remember = RememberNativeTool(memory)
        val recall = RecallNativeTool(memory)
        val forget = ForgetNativeTool(memory)
        val readDoc = FilePickerHelper.documentTool(context)
        val clock = ClockNativeTool()
        val readWeb = ModelProviderFactory.createReadWebTool(SourceLedger(TemporaryChat.ledgerRoot(context, kotlin.coroutines.coroutineContext)))
        val tools = listOf(arithmetic, web, readWeb, read, save, remember, recall, forget, readDoc, clock)
        val registry = ModuleRegistry.forApp(context)
        val system = org.ecangi.agent.iaaa.cognitive.TurnBrief.attach(ActionPolicy.userQuestion(prompt), org.ecangi.agent.iaaa.deepmemory.DeepMemory.confirmed(context), org.ecangi.agent.iaaa.deepmemory.DeepMemory.add(context, memory, prompt, previous, org.ecangi.agent.iaaa.understanding.RequestUnderstanding.deepSystem(ActionPolicy.userQuestion(prompt), systemMessages(
            (tools + registry.enabledTools().map { it.tool }).map { it.definition.name to it.definition.description },
            registry.rows.value.filter { it.enabled }.map { it.name },
            java.time.LocalDate.now().toString(), java.time.ZoneId.systemDefault().id)))).let { kotlin.coroutines.coroutineContext[VoiceResponse.Preference]?.attach(it) ?: it }
        val provider = ModelProviderFactory.create(context)
        val improvementLog = FailureLog(File(context.filesDir, "improvement_log.json")).takeIf { kotlin.coroutines.coroutineContext[TemporaryChat.Key] == null }
        val question = ActionPolicy.userQuestion(prompt)
        val understanding = org.ecangi.agent.iaaa.understanding.RequestUnderstanding
        val identity = kotlin.coroutines.coroutineContext[ResearchTurnIdentity]
        val privateResearch = kotlin.coroutines.coroutineContext[TemporaryChat.Key] != null || prompt.startsWith(ActionPolicy.QUESTION_PREFIX) || ActionPolicy.ownerForbidsPersistence(question)
        val checkpoint = org.ecangi.agent.iaaa.research.ResearchCheckpoint.forTurn(context.filesDir, identity?.sessionId, identity?.turnId, privateResearch)
        val resuming = checkpoint?.hasSaved() == true; if (identity?.requireExisting == true && !resuming) throw ResearchPaused(false)
        val plan = if (resuming) null else understanding.prepare(ModelProviderFactory.createPlanner(context), prompt,
            historyContext(previous, emptyMap()), org.ecangi.agent.iaaa.deepmemory.DeepMemory.confirmed(context).map { it.text })
        if (resuming || understanding.deepResearch(plan, prompt)) {
            val persistentRun = checkpoint?.takeIf { understanding.allowsMemoryLearning(plan, question) }
            val engine = DeepResearchEngine(provider, web, readWeb, preferOriginal = ::preferOriginal,
                exa = ExaPages({ GroqKeyStore(context, "exa").read() }, SourceLedger(TemporaryChat.ledgerRoot(context, kotlin.coroutines.coroutineContext))),
                checkpoint = persistentRun)
            val deep = try { engine.run(question, system) }
                catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
            if (deep != null) {
                SelfObservation.observe(improvementLog, question, deep, backedShare(deep.text, deep.toolResults), prompt)
                return deep
            }
            if (resuming || engine.resumePending || persistentRun != null) throw ResearchPaused(checkpoint?.hasSaved() == true)
        }
        val answer = try { NativeToolOrchestrator(
            provider,
            tools,
            mapOf(
                arithmetic.definition.name to ToolPermission.READ_ONLY,
                web.definition.name to ToolPermission.READ_ONLY,
                read.definition.name to ToolPermission.READ_ONLY,
                // Writes need the owner's own words (RunPolicy.autoApproves); anything else shows him the exact text first.
                save.definition.name to ToolPermission.APPROVAL_REQUIRED,
                remember.definition.name to ToolPermission.APPROVAL_REQUIRED,
                recall.definition.name to ToolPermission.READ_ONLY,
                forget.definition.name to ToolPermission.APPROVAL_REQUIRED,
                readDoc.definition.name to ToolPermission.READ_ONLY,
                clock.definition.name to ToolPermission.READ_ONLY,
                readWeb.definition.name to ToolPermission.READ_ONLY
            ),
            approvals,
            reviewer = reviewerFor(provider, ActionPolicy.userQuestion(prompt)),
            preferOriginal = ::preferOriginal
        ).run(prompt, historyContext(if (PhoneCommand.isCommand(question)) emptyList() else previous, runCatching { SourceLedger(TemporaryChat.ledgerRoot(context, kotlin.coroutines.coroutineContext)).list().associate { it.sourceId to it.url } }.getOrDefault(emptyMap())), systemMessages = system, envelopeMode = true)
        } catch (e: Exception) {
            if (e !is kotlinx.coroutines.CancellationException) SelfObservation.observeError(improvementLog, question, e)
            throw e
        }
        SelfObservation.observe(improvementLog, question, answer, backedShare(answer.text, answer.toolResults), prompt)
        ProviderFailure.unavailableOrNull(answer, prompt)?.let { throw it }
        return answer
    }
    /** Share of factual sentences backed by a quote or derived from quotes; null when nothing is checkable. */
    private fun backedShare(text: String, records: List<ToolExecutionRecord>): Double? {
        val result = (assemble(text, records, AnswerSourceFlow().sessionSources(records))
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
        listOfNotNull(org.ecangi.agent.iaaa.cite.TranslationRequest.let { t -> if (t.isRequest(question) && t.target(question) != null) t.review(question, text) else review(text, records) },
            if (org.ecangi.agent.iaaa.understanding.RequestUnderstanding.let { u -> u.deepResearch(u.cached(question), question) }) deepCritique(provider, text, records) else null, org.ecangi.agent.iaaa.cognitive.AnswerQuality.review(question, text))
            .takeIf { it.isNotEmpty() }?.joinToString("\n\n")
    }
    private suspend fun deepCritique(provider: LLMProvider, text: String, records: List<ToolExecutionRecord>): String? {
        val parsed = AnswerEnvelopeParser.parse(text) as? AnswerEnvelopeParser.Parsed.Ok ?: return null
        val result = (assemble(text, records, AnswerSourceFlow().sessionSources(records))
            as? ChatAnswerAssembler.Outcome.Verified)?.result ?: return null
        if (result.mode != CitedAnswerVerifier.Mode.RESEARCH ||
            !DeepAnalysis.needsCritic(parsed.envelope.answer, result.factualCount)) return null
        return DeepAnalysis.critique(provider, parsed.envelope.answer)
    }
    internal fun review(text: String, records: List<ToolExecutionRecord>): String? {
        val parsed = AnswerEnvelopeParser.parse(text) as? AnswerEnvelopeParser.Parsed.Ok
        val researchUsed = records.any { it.name == "web_search" || it.name == "read_web_page" }
        if (researchUsed && parsed != null && parsed.envelope.citations.isEmpty())
            return "Research tools were used. Revise the answer in research mode with inline citations and verbatim quotes from pages read. Do not invent evidence; state what could not be verified. Answer with the same JSON envelope." +
                pagesRead(records)
        val outcome = assemble(text, records, AnswerSourceFlow().sessionSources(records))
        return if (outcome is ChatAnswerAssembler.Outcome.Verified)
            RevisionRound.request(outcome.result)?.plus(pagesRead(records)) else null
    }

    private fun assemble(text: String, records: List<ToolExecutionRecord>,
                         sources: Map<String, String>): ChatAnswerAssembler.Outcome {
        val toolsUsed = records.any {
            it.success && (it.name == "read_web_page" || it.name == "web_search")
        }
        val computed = records.filter { it.name == "arithmetic" && it.success }
            .mapNotNull { runCatching { JSONObject(it.output).get("result").toString() }.getOrNull() }
            .toSet()
        val checker = SourceSupportChecker()
        val quoteCheck = object : CitedAnswerVerifier.QuoteCheck {
            override fun reasonOrNull(sourceId: String, quote: String): String? {
                val r = checker.checkLiteralQuote(sourceId, quote, sources)
                return if (r.status == "SUPPORTED") null else (r.reason ?: "no_matching_quote")
            }
            override fun sourceFor(quote: String): String? =
                sources.keys.firstOrNull { reasonOrNull(it, expand(it, quote)) == null }

            override fun expand(sourceId: String, quote: String): String {
                if (checker.checkLiteralQuote(sourceId, quote, sources).reason != "quote_too_short") return quote
                val page = sources[sourceId] ?: return quote
                if (quote.isBlank()) return quote
                val candidates = page.lineSequence().filter { it.contains(quote) }.flatMap { line ->
                    sequenceOf(line) + Regex("""[^.!?。！？]+(?:[.!?。！？]+(?=\s|$)|$)""")
                        .findAll(line).map { it.value.trim() }
                }
                return candidates.firstOrNull { it.length <= 300 && it.contains(quote) &&
                    checker.checkLiteralQuote(sourceId, it, sources).status == "SUPPORTED" }
                    ?: QuoteWidening.widen(page, quote) {
                        checker.checkLiteralQuote(sourceId, it, sources).status == "SUPPORTED" } ?: quote
            }

            private val numbersByPage = mutableMapOf<String, Set<String>>()
            override fun pageNumbers(sourceId: String): Set<String> =
                numbersByPage.getOrPut(sourceId) { sources[sourceId]?.let { NumberTokens.extract(it) } ?: emptySet() }
        }
        return if (text == AnswerSourceFlow.RESPONSE_TRUNCATED_MARKER)
            ChatAnswerAssembler.Outcome.Legacy(text)
        else ChatAnswerAssembler.assemble(text, toolsUsed, quoteCheck, computed)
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
              question: String = "", attachmentText: String = "", ensureRunning: () -> Unit = {}): Reply =
        AttachmentEchoGuard.finish(attachmentText, replyRaw(response, sourceFlow, failedText, question, ensureRunning), response.toolResults, question)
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
        val outcome = assemble(response.text, response.toolResults, sources)
        return when (outcome) {
            is ChatAnswerAssembler.Outcome.Legacy -> {
                val examined = sourceFlow.verifyClaims(outcome.raw, sources, ensureRunning)
                // Legacy lines live only in screen memory; the marker shows "verification details unavailable" after a rebuild.
                Reply(ChatMessage("assistant", examined.displayText,
                    verification = if (examined.lines != null) LEGACY_VERIFICATION else null), examined.lines, null)
            }
            is ChatAnswerAssembler.Outcome.Verified ->
                Reply(ChatMessage("assistant", outcome.result.plainText,
                    verification = VerificationCodec.encode(outcome.result)), null, outcome.result)
            is ChatAnswerAssembler.Outcome.Failed ->
                Reply(ChatMessage("assistant", failedText(outcome.code)), null, null)
        }
    }
}
