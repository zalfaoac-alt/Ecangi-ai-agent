package org.ecangi.agent.iaaa.provider

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.CancellationException
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.ToolLimitEnding
import org.ecangi.agent.iaaa.cognitive.DeepThinking
import org.ecangi.agent.iaaa.governance.OutboundPolicy
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.promises.PromiseMailRead
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import kotlin.coroutines.coroutineContext

/**
 * The owner's own second mind inside one request. With his consent it gets the same conversation, memory and tools as
 * DeepSeek; without it, only what the text-only backup may see and no tools. Once it takes over it finishes the
 * request, so a long task does not wait for a dead service before every step.
 */
class BackupRoute(private val model: BackupModel, private val provider: LLMProvider) {
    @Volatile private var engaged = false
    /** The main mind needs his consent to see everything; without it this model is only a text backup. */
    private val main = model.first && model.shareAll

    /** True when this step should go here before DeepSeek is tried. */
    fun leads(): Boolean = main || engaged

    /** The answer, or null when this model could not answer. Reaching its budget is reported, never bypassed. */
    suspend fun attempt(messages: JSONArray, tools: JSONArray, choice: String): ModelTurn? {
        val turn = try {
            if (model.shareAll) provider.complete(messages, tools, choice)
            else provider.complete(OutboundPolicy.forFallback(messages), JSONArray(), "none")
        } catch (e: CancellationException) {
            throw e
        } catch (e: ProviderFailure.Unavailable) {
            throw e
        } catch (_: Exception) {
            null
        }?.takeIf { !it.content.isNullOrBlank() || it.toolCalls.isNotEmpty() }
        engaged = turn != null && !main
        return turn?.let { finish(it, messages) }
    }

    private suspend fun finish(turn: ModelTurn, messages: JSONArray): ModelTurn {
        val depth = coroutineContext[DeepThinking]
        if (main) {
            depth?.completed(DeepThinking.FAST)
            return turn
        }
        depth?.abandonDeep()
        depth?.completed(DeepThinking.FALLBACK_MODEL)
        val text = turn.content
        if (text.isNullOrBlank() || turn.toolCalls.isNotEmpty()) return turn
        val language = ToolLimitEnding.languageOf(coroutineContext[PhoneIntents.Owner]?.text ?: lastQuestion(messages))
        return turn.copy(content = marked(text, notice(model.name, model.shareAll, language)))
    }

    companion object {
        /** Self-checks and private mail scans were approved for one named provider only. */
        suspend fun allowed(): Boolean =
            coroutineContext[SelfCheckBoundary.Key] == null && coroutineContext[PromiseMailRead.Key] == null

        /** The configured model, only when its exact address, name and key passed the exam. */
        fun of(context: Context): BackupRoute? {
            val store = BackupModel.Store(context)
            val model = store.read()
            val key = store.key()
            return if (model == null || !model.accepted(key)) null
            else BackupRoute(model, OpenAiCompatibleProvider(model, key, meter(context, model.name)))
        }

        fun meter(context: Context, name: String): ModelMeter = object : ModelMeter {
            private val store = SpendMeter.Store(context)
            override fun before() {
                val now = store.status(SpendMeter.BACKUP)
                if (now.reached) throw SpendMeter.BudgetReached(SpendMeter.BACKUP, context.getString(
                    R.string.spend_budget_reached, name, SpendMeter.usd(now.month), SpendMeter.usd(now.budget ?: 0)))
            }
            override fun after(micros: Long?) = store.record(SpendMeter.BACKUP, Instant.now(), micros)
        }

        /** Android's own check that the active network really reaches the internet. */
        fun online(context: Context): Boolean = runCatching {
            val manager = context.getSystemService(ConnectivityManager::class.java)
            manager.getNetworkCapabilities(manager.activeNetwork)
                ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        }.getOrDefault(false)

        private fun lastQuestion(messages: JSONArray): String = (messages.length() - 1 downTo 0)
            .mapNotNull { messages.optJSONObject(it) }.firstOrNull { it.optString("role") == "user" }
            ?.optString("content").orEmpty()

        /** Pure: said by Eagle itself, so the owner always knows which mind answered and with what limits. */
        internal fun notice(name: String, full: Boolean, language: String): String = when (language) {
            "ar" -> "⚠️ رد من المزوّد البديل ($name)" + if (full) "." else " بدون أدوات ولا بحث ولا ذاكرة."
            "fr" -> "⚠️ Réponse du fournisseur de secours ($name)" + if (full) "." else ", sans outils, recherche ni mémoire."
            else -> "⚠️ Answer from the backup provider ($name)" + if (full) "." else ", without tools, search or memory."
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
