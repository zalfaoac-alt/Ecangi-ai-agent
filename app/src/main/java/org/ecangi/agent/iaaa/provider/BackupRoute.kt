package org.ecangi.agent.iaaa.provider

import android.content.Context
import kotlinx.coroutines.CancellationException
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.GeminiFallbackProvider
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.StructuredReplyScope
import org.ecangi.agent.iaaa.ToolLimitEnding
import org.ecangi.agent.iaaa.cognitive.DeepThinking
import org.ecangi.agent.iaaa.governance.OutboundPolicy
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.promises.PromiseMailRead
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.coroutineContext

/**
 * The second mind inside one request. With the owner's consent ([full]) it gets the same conversation, memory and tools
 * as the main one; without it, only his current question, and any tool it asks for is refused. Once it takes over it
 * finishes the request, so a long task does not wait for a dead service before every step.
 */
class BackupRoute(internal val name: String, private val full: Boolean, private val provider: LLMProvider,
                  private val main: Main = Main.DEEPSEEK) {
    /** Whose place this route takes. */
    enum class Main { DEEPSEEK, OWNERS_MODEL }

    @Volatile var engaged = false
        private set

    /** The service itself, only when he allowed it to see everything. Asking it here does not make it take over. */
    internal fun whole(): LLMProvider? = provider.takeIf { full }

    /** When the main mind is his own model, any refusal of it (a removed model, for example) goes to DeepSeek. */
    fun takesAnyFailure(e: Throwable): Boolean = main == Main.OWNERS_MODEL && when (e) {
        is RequestTooLarge -> true
        is CancellationException, is ProviderFailure.Unavailable -> false
        is CompatibleHttpError -> e.code == TOO_LARGE || e.kind in others
        else -> e is Exception
    }

    /** The answer, or null when this model could not answer. Reaching its budget is reported, never bypassed. */
    suspend fun attempt(messages: JSONArray, tools: JSONArray, choice: String): ModelTurn? {
        // A question-only backup has no authority to receive an internal reasoning contract or its context.
        if (!full && StructuredReplyScope.active()) return null
        val turn = try {
            if (full) provider.complete(messages, tools, choice)
            // It was offered no tools, so a tool request from it is not an answer and never reaches the tool gate.
            else limited(messages)?.let { provider.complete(it, JSONArray(), "none").copy(toolCalls = emptyList()) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: RequestTooLarge) {
            null
        } catch (e: ProviderFailure.Unavailable) {
            throw e
        } catch (_: Exception) {
            null
        }?.takeIf { !it.content.isNullOrBlank() || it.toolCalls.isNotEmpty() }
        engaged = turn != null
        return turn?.let { finish(it, messages) }
    }

    private suspend fun finish(turn: ModelTurn, messages: JSONArray): ModelTurn {
        // DeepSeek keeps and reports its own depth; another model never claims one.
        if (main == Main.DEEPSEEK) coroutineContext[DeepThinking]?.let {
            it.abandonDeep()
            it.completed(DeepThinking.FALLBACK_MODEL)
        }
        val text = turn.content
        val language = ToolLimitEnding.languageOf(coroutineContext[PhoneIntents.Owner]?.text ?: lastQuestion(messages))
        return if (StructuredReplyScope.active() || text.isNullOrBlank() || turn.toolCalls.isNotEmpty()) turn
            else turn.copy(content = marked(text, notice(name, full, language)))
    }

    companion object {
        private const val TOO_LARGE = 413
        /** Failures of the service or the account; a request that Eagle itself made wrong stays an error. */
        private val others = setOf(CompatibleHttpError.Kind.AUTHENTICATION, CompatibleHttpError.Kind.BALANCE,
            CompatibleHttpError.Kind.MODEL_NOT_FOUND, CompatibleHttpError.Kind.RATE_LIMIT,
            CompatibleHttpError.Kind.SERVER)

        /** Self-checks and private mail scans were approved for one named provider only. */
        suspend fun allowed(): Boolean =
            coroutineContext[SelfCheckBoundary.Key] == null && coroutineContext[PromiseMailRead.Key] == null

        /** His model behind DeepSeek, or DeepSeek behind his model when he made that the main mind. */
        fun of(context: Context): BackupRoute? = BackupMind.of(context)?.let { mind ->
            when {
                !mind.model.main -> BackupRoute(mind.model.name, mind.model.shareAll, mind.provider(context))
                runCatching { GroqKeyStore(context, "deepseek").read() }.getOrDefault("").isBlank() -> null
                else -> BackupRoute("DeepSeek", true, ModelProviderFactory.deepSeek(context), Main.OWNERS_MODEL)
            }
        }

        /** Told that it has no tools here, so it never claims an action or a search. */
        private suspend fun limited(messages: JSONArray): JSONArray? {
            val words = coroutineContext[PhoneIntents.Owner]?.text
            val allowed = OutboundPolicy.questionOnly(messages, words) ?: return null
            val note = JSONObject().put("role", "system").put("content", GeminiFallbackProvider.NOTE)
            return JSONArray().put(note).also {
                for (i in 0 until allowed.length()) it.put(allowed.get(i))
            }
        }

        private fun lastQuestion(messages: JSONArray): String = (messages.length() - 1 downTo 0)
            .mapNotNull { messages.optJSONObject(it) }.firstOrNull { it.optString("role") == "user" }
            ?.optString("content").orEmpty()

        /** Pure: said by Eagle itself, so the owner always knows which mind answered and with what limits. */
        internal fun notice(name: String, full: Boolean, language: String): String = when (language) {
            "ar" -> "⚠️ رد من المزوّد البديل ($name)" + if (full) "." else " بدون أدوات ولا بحث ولا ذاكرة."
            "fr" -> "⚠️ Réponse du fournisseur de secours ($name)" +
                if (full) "." else ", sans outils, recherche ni mémoire."
            else -> "⚠️ Answer from the backup provider ($name)" +
                if (full) "." else ", without tools, search or memory."
        }

        /** Pure: puts [notice] once on an answer. Structured replies that are not answers stay untouched. */
        internal fun marked(text: String, notice: String): String {
            val bare = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            val json = runCatching { JSONObject(bare) }.getOrNull()
            fun once(value: String) = notice + "\n\n" + value.replace(notice, "").trim()
            return when {
                json?.has("answer") == true -> json.put("answer", once(json.optString("answer"))).toString()
                json != null || bare.startsWith("[") -> text
                else -> once(text)
            }
        }
    }
}
