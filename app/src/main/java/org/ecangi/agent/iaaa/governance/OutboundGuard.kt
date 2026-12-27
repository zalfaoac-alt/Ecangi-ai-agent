package org.ecangi.agent.iaaa.governance

import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.stream.DeepSeekStreamRead
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.coroutineContext

/**
 * PRC-10, 11, 12: the only way of a request to a model. The private values are replaced on the phone, then the finished
 * request is read again from the start; when anything is still there, or the check itself fails, nothing is sent and no
 * other service is tried. There is no switch that turns this off.
 */
internal object OutboundGuard {
    /** The request stayed on the phone. */
    class Blocked : ProviderFailure.Unavailable(
        tr("لم أرسل طلبك: تعذّر إخفاء رقم أو كلمة سر فيه قبل خروجه من هاتفك. احذفه من رسالتك ثم أعد الإرسال."))

    /** Names of things, not his words: a service's own numbers must reach it unchanged. */
    private val IDS = setOf("id", "tool_call_id", "role", "type", "name", "mime_type", "mimeType", "data", "file_uri", "fileUri")

    suspend fun through(messages: JSONArray, ask: suspend (JSONArray) -> ModelTurn): ModelTurn {
        val hidden = protect(messages)
        DeepSeekStreamRead.streamFor(coroutineContext)?.names = hidden
        PrivacyRecord.sent(hidden.counts, Reidentification.left(hidden.messages))
        return hidden.back(ask(hidden.messages), coroutineContext[PhoneIntents.Owner]?.text.orEmpty())
    }

    fun protect(messages: JSONArray): Pseudonyms = checked {
        Pseudonyms.hide(messages).also { inspect(it.messages) } }

    /** The last look: every text of the finished request. */
    fun inspect(request: Any?) {
        when (request) {
            is String -> if (PrivateValues.find(request).isNotEmpty()) throw Blocked()
            is JSONArray -> for (i in 0 until request.length()) inspect(request.opt(i))
            is JSONObject -> request.keys().forEach { if (it !in IDS) inspect(request.opt(it)) }
        }
    }

    /** A check that breaks stops the request; it never lets it through. */
    private inline fun <T> checked(work: () -> T): T = try {
        work()
    } catch (blocked: Blocked) {
        throw blocked
    } catch (@Suppress("TooGenericExceptionCaught") _: Exception) {
        throw Blocked()
    } catch (_: StackOverflowError) {
        throw Blocked()
    }

    /** A request to Google's format: its texts are hidden the same way, its answer gets the values back. */
    suspend fun throughGemini(body: String, ask: suspend (String) -> String): String {
        val (safe, hidden) = checked { gemini(body) }
        PrivacyRecord.sent(hidden.counts)
        val answer = ask(safe)
        return if (hidden.counts.isEmpty()) answer else runCatching {
            JSONObject(answer).also { root -> texts(root) { hidden.back(it) } }.toString() }.getOrElse { hidden.back(answer) }
    }

    /** All its texts go through one list of names, as if they were messages. */
    private fun gemini(body: String): Pair<String, Pseudonyms> {
        val root = if (body.trimStart().startsWith("{")) JSONObject(body) else null
        val all = ArrayList<String>()
        if (root == null) all += body else texts(root) { all += it; it }
        val hidden = Pseudonyms.hide(JSONArray(all.map { JSONObject().put("role", "user").put("content", it) }))
        inspect(hidden.messages)
        if (hidden.counts.isEmpty()) return body to hidden
        val safe = (0 until hidden.messages.length()).map { hidden.messages.getJSONObject(it) }
            .filter { it.getString("role") == "user" }.map { it.getString("content") }.iterator()
        val sent = if (root == null) safe.next() else root.also { texts(it) { safe.next() } }.toString()
        return sent to hidden
    }

    private fun texts(node: Any?, change: (String) -> String) {
        when (node) {
            is JSONArray -> for (i in 0 until node.length()) texts(node.opt(i), change)
            is JSONObject -> node.keys().asSequence().toList().forEach { key ->
                val value = node.opt(key)
                if (key == "text" && value is String) node.put(key, change(value)) else texts(value, change)
            }
        }
    }
}
