package org.ecangi.agent.iaaa

import kotlinx.coroutines.CancellationException
import org.ecangi.agent.cleanv2.FilePickerHelper
import org.ecangi.agent.iaaa.provider.BackupRoute
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * When DeepSeek cannot answer, the owner's own backup model ([backup]) takes over when he has set one.
 * Otherwise (no connection to it, its servers fail, the balance is empty, the key is rejected),
 * the same conversation goes to Gemini — the key and host Eagle already uses for images — without tools, and
 * the answer says so. If Gemini fails too, the original DeepSeek error is reported unchanged.
 */
class GeminiFallbackProvider(
    primary: LLMProvider,
    private val gemini: suspend (String) -> String,
    private val geminiReady: () -> Boolean,
    private val backup: BackupRoute?,
    private val online: () -> Boolean
) : LLMProvider {
    private val configuredPrimary = primary
    internal var freeFirst: org.ecangi.agent.iaaa.provider.FreeFirstRoute? = null
    internal var freePaidPrimary: LLMProvider? = null
    /** Set when his paid primary leads and free services follow it. */
    internal var paidFirst: org.ecangi.agent.iaaa.provider.PaidFirstRoute? = null
    /** Tells him when his paid service stops and which one goes on. */
    internal var told: org.ecangi.agent.iaaa.provider.ServiceTold? = null
    private var why: Throwable? = null
    val primary: LLMProvider get() = paidFirst?.pinnedProvider() ?: freeFirst?.pinnedProvider()
        ?: if (freeFirst?.usingPaid == true) checkNotNull(freePaidPrimary) else configuredPrimary

    /** Without a backup model: Gemini's text-only answer, exactly as before. */
    constructor(primary: LLMProvider, gemini: suspend (String) -> String, geminiReady: () -> Boolean) :
        this(primary, gemini, geminiReady, null, { false })

    companion object {
        const val NOTE = "DeepSeek is unavailable right now, so you answer without web search or tools. Do not " +
            "claim the deep-thinking route completed."

        /** Pure: the backup notice, added by Eagle itself (not left to the model), in the owner's language. */
        fun banner(lang: String) = when (lang) {
            "ar" -> "⚠️ رد احتياطي من Gemini بدون بحث (DeepSeek غير متاح الآن)."
            "fr" -> "⚠️ Réponse de secours de Gemini, sans recherche (DeepSeek indisponible)."
            else -> "⚠️ Backup answer from Gemini, without search (DeepSeek unavailable)."
        }

        /** Pure: puts the banner on the answer, inside Eagle's JSON reply when there is one. */
        fun withBanner(text: String, lang: String): String {
            val bare = text.trim().removePrefix("```json").removePrefix("```JSON").removePrefix("```").removeSuffix(
                "```").trim()
            val json = runCatching { JSONObject(bare) }.getOrNull()
            // never twice
            fun clean(s: String) = listOf("ar", "fr", "en").fold(s) { acc, l -> acc.replace(banner(l), "") }.trim()
            return if (json != null && json.has("answer")) json.put(
                "answer", banner(lang) + "\n\n" + clean(json.optString("answer"))).toString()
                else banner(lang) + "\n\n" + clean(text)
        }

        /**
         * Pure: OpenAI-style messages → a Gemini request (system text, then user/model turns; tool results as text).
         */
        fun request(all: JSONArray): String {
            // Never wider than allowed.
            val messages = org.ecangi.agent.iaaa.governance.OutboundPolicy.forFallback(all)
            val system = StringBuilder(NOTE)
            val contents = JSONArray()
            for (i in 0 until messages.length()) {
                val m = messages.optJSONObject(i) ?: continue
                val content = m.optString("content").takeIf { it.isNotBlank() && it != "null" } ?: continue
                when (m.optString("role")) {
                    // The owner's memory never goes to a second company, even in a backup answer.
                    "system" -> if (!content.contains(
                        org.ecangi.agent.iaaa.deepmemory.DeepMemory.MARKER)) system.append("\n\n").append(content)
                    "assistant" -> contents.put(turn("model", content))
                    // Tool results can hold private data (calendar, notifications, memory): they never go to a second
                    // company.
                    "tool" -> contents.put(turn("user", "(A tool result is hidden in this backup answer.)"))
                    else -> contents.put(turn("user", content))
                }
            }
            return JSONObject().put("system_instruction", JSONObject()
                .put("parts", JSONArray().put(JSONObject().put("text", system))))
                .put("contents", contents).toString()
        }

        private fun turn(role: String, text: String) =
            JSONObject().put("role", role).put("parts", JSONArray().put(JSONObject().put("text", text)))

        /**
         * Pure: should this failure go to Gemini now? Balance/key problems: at once. Server errors and timeouts: only
         * after DeepSeek was already retried [transientSoFar] times. No internet at all (Gemini cannot help) and
         * Eagle's own bad requests: never.
         */
        fun fallsBack(e: Throwable, transientSoFar: Int = TRANSIENT_TRIES): Boolean = when {
            e is ProviderFailure.Unavailable -> false   // the owner's budget was reached: never spend elsewhere instead
            e is CancellationException || e is java.net.UnknownHostException || e is java.net.ConnectException -> false
            e is DeepSeekKeyMissing || Regex("HTTP (401|402|403|429)").containsMatchIn(e.message.orEmpty()) -> true
            e is IOException && Regex("HTTP (400|404|422)").containsMatchIn(e.message.orEmpty()) -> false
            e is IOException -> transientSoFar >= TRANSIENT_TRIES  // server errors, timeouts, broken streams
            else -> false
        }
        const val TRANSIENT_TRIES = 3

        /** Pure: DeepSeek's own address cannot be reached while the phone's internet works: its outage, not ours. */
        fun outage(e: Throwable, transientSoFar: Int, online: () -> Boolean): Boolean =
            (e is java.net.UnknownHostException || e is java.net.ConnectException) &&
                transientSoFar >= TRANSIENT_TRIES && online()
    }
    private val tries = FailedTries()

    /** Another mind than the one answering now, when he allowed it to see everything; null when there is none. */
    internal suspend fun independent(): LLMProvider? = backup?.takeIf { BackupRoute.allowed() }?.let {
        if (it.engaged) configuredPrimary else it.whole()
    }

    override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
        val freeResult = tryFree(messages, tools, toolChoice) ?: paidFirst?.takeIf { BackupRoute.allowed() }?.let {
            follow -> follow.attempt(messages, tools, toolChoice)?.let { named(it, follow.selectedName) } }
        if (freeResult != null) return freeResult
        val route = backup?.takeIf { BackupRoute.allowed() }
        val leading = route?.takeIf { it.engaged }
        return leading?.attempt(messages, tools, toolChoice)
            ?: primaryOr(messages, tools, toolChoice, route.takeIf { leading == null })
    }

    private suspend fun tryFree(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn? {
        // Only the direct owner-chat factory installs this optional route.
        val free = freeFirst
        if (free == null || !BackupRoute.allowed()) return null
        val selected = free.attempt(messages, tools, toolChoice)
        return when {
            selected != null -> named(selected, free.selectedName)
            // Paid permission is bound to the chosen primary, not arbitrary legacy fallback.
            free.usingPaid -> paidOrFree(free, messages, tools, toolChoice)
            else -> null
        }
    }

    private suspend fun named(turn: ModelTurn, name: String?): ModelTurn {
        val text = turn.content
        val owner = kotlin.coroutines.coroutineContext[org.ecangi.agent.iaaa.phone.PhoneIntents.Owner]?.text
        val language = ToolLimitEnding.languageOf(owner.orEmpty())
        return if (StructuredReplyScope.active() || text.isNullOrBlank() || turn.toolCalls.isNotEmpty()) turn
            else turn.copy(content = BackupRoute.marked(text, listOfNotNull(
                BackupRoute.notice(checkNotNull(name), true, language),
                why?.let { told?.why(it, language) }).joinToString(" ")))
    }

    /** His paid primary; once it is really out (no balance, or down after the retries), a free one that is ready. */
    private suspend fun paidOrFree(free: org.ecangi.agent.iaaa.provider.FreeFirstRoute, messages: JSONArray,
                                   tools: JSONArray, toolChoice: String, begun: Long = tries.begin()): ModelTurn = try {
        checkNotNull(freePaidPrimary).complete(messages, tools, toolChoice).also { tries.answered() }
    } catch (reached: org.ecangi.agent.iaaa.spend.SpendMeter.BudgetReached) {
        throw told?.stopped(reached, true) ?: reached
    } catch (e: IOException) {
        val turn = if (!fallsBack(e, tries.failed(begun))) null
            else free.also { it.paidCouldNotAnswer() }.attempt(messages, tools, toolChoice)
        turn?.let { named(it, free.selectedName) } ?: throw e
    }

    private suspend fun primaryOr(messages: JSONArray, tools: JSONArray, toolChoice: String,
                                  route: BackupRoute?, begun: Long = tries.begin()): ModelTurn = try {
        configuredPrimary.complete(messages, tools, toolChoice).also {
            tries.answered()
            paidFirst?.paidAnswered()
        }
    } catch (e: Throwable) {
        val failed = if (e is IOException) tries.failed(begun) else tries.count
        val gone = fallsBack(e, failed) || outage(e, failed, online)
        val next = route?.takeIf { gone || it.takesAnyFailure(e) }
        val checking = kotlin.coroutines.coroutineContext[SelfCheckBoundary.Key] != null
        if (checking) throw e
        // Under his choice "paid first, then free" nobody else follows, neither the backup model nor Gemini.
        val follow = paidFirst?.takeIf { BackupRoute.allowed() }
        if (follow != null) follow.after(e, gone || next != null, messages, tools, toolChoice)
        else if (!gone && next == null) throw told?.stopped(e, false) ?: e
        else next?.instead(messages, tools, toolChoice) ?: geminiAnswer(messages, e.takeIf { gone }) ?: throw e
    }

    /** Where the answer cannot name the service that gave it, he is told beside it. */
    private suspend fun BackupRoute.instead(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn? =
        attempt(messages, tools, toolChoice)?.also { if (StructuredReplyScope.active()) told?.answered(name) }

    /**
     * After his paid primary a free service, also when its budget is reached or none is set: that opens no other paid
     * one. He is told before it is asked; when none can go on, he is told that Eagle stopped.
     */
    private suspend fun org.ecangi.agent.iaaa.provider.PaidFirstRoute.after(cause: Throwable, failed: Boolean,
        messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
        val budget = cause is org.ecangi.agent.iaaa.spend.SpendMeter.BudgetReached
        if (!budget && !failed) throw cause
        why = cause
        // In the chat the answer itself says it; work behind his back waits when he could not be told.
        val untold = canGoOn() && told?.moving(cause) == false && !attended()
        val turn = if (untold) null else takeOver(messages, tools, toolChoice, outage = !budget)
        if (turn != null) return named(turn, selectedName)
        throw (if (untold) told?.untold(cause) else told?.stopped(cause, true)) ?: cause
    }

    /** Null when Gemini may not or could not answer; the original error is then reported unchanged. */
    private suspend fun geminiAnswer(messages: JSONArray, cause: Throwable?): ModelTurn? {
        val owner = kotlin.coroutines.coroutineContext[org.ecangi.agent.iaaa.phone.PhoneIntents.Owner]?.text
        val allowed = if (StructuredReplyScope.active() || cause == null || !geminiReady()) null
            else org.ecangi.agent.iaaa.governance.OutboundPolicy.forGemini(messages, owner)
        if (allowed == null) return null
        org.ecangi.agent.iaaa.modules.WorkLease.require()
        val text = try { FilePickerHelper.visionTextFromResponse(gemini(request(allowed))) }
            catch (c: CancellationException) { throw c } catch (_: Throwable) { "" }
        return if (text.isBlank()) null else geminiTurn(messages, text)
    }

    private suspend fun geminiTurn(messages: JSONArray, text: String): ModelTurn {
        // The owner's own words (not a format-retry prompt) decide the notice's language.
        val owner = kotlin.coroutines.coroutineContext[org.ecangi.agent.iaaa.phone.PhoneIntents.Owner]?.text
            ?: (messages.length() - 1 downTo 0).mapNotNull { messages.optJSONObject(it) }.firstOrNull {
                it.optString("role") == "user" }?.optString("content")
        kotlin.coroutines.coroutineContext[org.ecangi.agent.iaaa.cognitive.DeepThinking]?.let {
            it.abandonDeep()
            it.completed(org.ecangi.agent.iaaa.cognitive.DeepThinking.FALLBACK_MODEL)
        }
        return ModelTurn(withBanner(text, ToolLimitEnding.languageOf(owner.orEmpty())), finishReason = "stop")
    }
}

/** Failures in a row of the paid primary. Questions under way together met one outage, which counts as one try. */
private class FailedTries {
    var count = 0
        @Synchronized get
        private set
    private var clock = 0L
    private var counted = 0L

    @Synchronized fun begin(): Long = ++clock
    @Synchronized fun answered() { count = 0 }
    @Synchronized fun failed(begun: Long): Int {
        if (begun > counted) { count++; counted = ++clock }
        return count
    }
}

private suspend fun attended(): Boolean = kotlin.coroutines.coroutineContext.let {
    it[org.ecangi.agent.iaaa.phone.PhoneIntents.Owner] != null &&
        it[org.ecangi.agent.iaaa.phone.PhoneIntents.UnattendedKey] == null
}
