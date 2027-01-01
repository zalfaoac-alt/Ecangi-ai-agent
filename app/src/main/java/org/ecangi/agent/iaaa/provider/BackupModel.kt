package org.ecangi.agent.iaaa.provider

import android.content.Context
import android.content.SharedPreferences
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONObject
import java.security.MessageDigest

private const val MIN_CONTEXT_TOKENS = 1024

/**
 * Provider independence (owner's order, Dec 22 2026): one more thinking model, from any service that speaks the
 * OpenAI chat format, added in settings by address, key and model name. No app update is needed to change it.
 * [shareAll] is the owner's consent that it may see his memory and tool results; it is off until he turns it on.
 * [sees] is set when it also read the test picture. [passed] is the fingerprint of the exact
 * address, model and key that passed [ModelExam]; any change voids it.
 */
data class BackupModel(
    val name: String, val baseUrl: String, val model: String, val prices: Prices,
    val shareAll: Boolean = false, val first: Boolean = false, val passed: String = "", val sees: Boolean = false,
    val stream: Boolean = false, val contextLimit: Int? = null
) {
    /** USD per one million tokens, typed by the owner; zero for a free service. */
    data class Prices(val input: Double, val output: Double)

    /** The main mind needs his consent to see everything; without it this model is only a text backup. */
    val main: Boolean get() = first && shareAll

    val host: String get() = baseUrl.toHttpUrlOrNull()?.host.orEmpty()
    val endpoint: String get() = "$baseUrl/chat/completions"
    val isOpenRouter: Boolean get() = host in setOf("openrouter.ai", "eu.openrouter.ai", "us.openrouter.ai")

    fun fingerprint(key: String): String = MessageDigest.getInstance("SHA-256")
        .digest(("$baseUrl\n$model\n$key" + if (stream || contextLimit != null) "\n$stream\n$contextLimit" else "")
            .toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and BYTE) }

    /** Readable for him in approvals, and different after any change of address, model or key. */
    fun id(key: String): String = SpendMeter.BACKUP + ":" + host + "/" + model.filter { it in '!'..'~' }.take(MAX_ID) +
        "#" + fingerprint(key).take(SHORT)

    fun accepted(key: String): Boolean = key.isNotBlank() && passed == fingerprint(key)

    /** Pure: a clear failure ends an earlier pass; an exam that could not be held changes nothing. */
    fun examined(result: ModelExam.Result, key: String, reads: Boolean): BackupModel = when (result) {
        ModelExam.Result.PASSED -> copy(passed = fingerprint(key), sees = reads)
        ModelExam.Result.UNREACHABLE, ModelExam.Result.BUDGET, ModelExam.Result.LIMIT -> this
        else -> copy(passed = "", sees = false)
    }

    /** Pure: micro-dollars for one reply, or null when the service reported no usable token counts. */
    fun costMicros(usage: JSONObject?): Long? {
        val input = tokens(usage, "prompt_tokens")
        val output = tokens(usage, "completion_tokens")
        // USD per million tokens and micro-dollars per token are the same number.
        return if (input == null || output == null) null else Math.round(input * prices.input + output * prices.output)
    }

    /** Pure: the most one request can cost at his prices: a token is never shorter than one byte. */
    fun mostMicros(request: JSONObject): Long {
        val output = request.optLong("max_tokens", request.optLong("max_completion_tokens"))
        val bytes = ProviderTurn.sized(request.toString()).toByteArray().size
        return Math.ceil(bytes * prices.input + output * prices.output).toLong()
    }

    private fun tokens(usage: JSONObject?, field: String): Long? =
        (usage?.opt(field) as? Number)?.toLong()?.takeIf { it >= 0 }

    fun toJson(): String = JSONObject().put("name", name).put("url", baseUrl).put("model", model)
        .put("input", prices.input).put("output", prices.output).put("share", shareAll).put("first", first)
        .put("passed", passed).put("sees", sees).put("stream", stream).put("context", contextLimit).toString()

    /** Only the non-secret part is kept here; the key stays in the encrypted key store. */
    class Store internal constructor(private val prefs: SharedPreferences, private val keys: Keys) {
        interface Keys { fun read(): String; fun save(value: String); fun clear() }

        constructor(context: Context) : this(
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE), secure(context))

        fun read(): BackupModel? = prefs.getString(FIELD, null)?.let(::fromJson)
        fun key(): String = runCatching { keys.read() }.getOrDefault("")
        fun keyFor(address: String): String = if (read()?.let { sameOrigin(it.baseUrl, address) } == true) key() else ""

        /** An empty [key] keeps the saved one, but never for another host: a key is not sent to a new company. */
        fun save(model: BackupModel, key: String): Boolean {
            val fresh = key.trim()
            // A key goes into a request header: anything but plain characters could only fail there.
            val plain = fresh.all { it in '!'..'~' }
            val previous = read()
            val previousKey = key()
            val usable = plain && (fresh.isNotEmpty() || keyFor(model.baseUrl).isNotBlank())
            if (usable) {
                write(null)
                if (fresh.isNotEmpty()) keys.save(fresh)
                val same = model.passed == model.fingerprint(key())
                val changed = previous != null && previous.fingerprint(previousKey) != model.fingerprint(key())
                val selected = if (changed) model.copy(shareAll = false, first = false) else model
                write(if (same && !changed) selected else selected.copy(passed = "", sees = false))
            }
            return usable
        }

        fun update(change: (BackupModel) -> BackupModel) { read()?.let { write(change(it)) } }

        fun remove() { write(null); keys.clear() }

        private fun write(model: BackupModel?) {
            val edit = prefs.edit()
            if (model == null) edit.remove(FIELD) else edit.putString(FIELD, model.toJson())
            check(edit.commit()) { "Backup model settings were not saved" }
        }
    }

    companion object {
        private const val PREFS = "eagle_backup_model"
        private const val FIELD = "model"
        private const val BYTE = 255
        private const val MAX_TEXT = 200
        private const val MAX_ID = 60
        private const val SHORT = 8
        private const val SUFFIX = "/chat/completions"

        private fun secure(context: Context) = object : Store.Keys {
            private val store = GroqKeyStore(context, "backup_model")
            override fun read() = store.read()
            override fun save(value: String) = store.save(value)
            override fun clear() = store.clear()
        }

        /** A typed secret belongs only to the valid origin at which the owner entered it. */
        internal fun draftKey(value: String, enteredAt: String, destination: String): String =
            value.trim().takeIf { sameOrigin(enteredAt, destination) }.orEmpty()

        internal fun sameOrigin(first: String, second: String): Boolean {
            val a = address(first)?.toHttpUrlOrNull() ?: return false
            val b = address(second)?.toHttpUrlOrNull()
            return b != null && a.host == b.host && a.port == b.port && a.scheme == b.scheme
        }

        /** Pure: a safe base address, or null. Only https, with no login, query or fragment in it. */
        fun address(raw: String): String? {
            val url = raw.trim().trimEnd('/').removeSuffix(SUFFIX).toHttpUrlOrNull() ?: return null
            val plain = url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null
            return if (url.isHttps && plain) url.toString().trimEnd('/') else null
        }

        /** Pure: what the owner typed, or null when a field is missing or wrong. */
        fun of(name: String, url: String, model: String, input: String, output: String): BackupModel? {
            val base = address(url)
            val prices = price(input)?.let { i -> price(output)?.let { o -> Prices(i, o) } }
            val id = model.trim().takeIf { it.length in 1..MAX_TEXT && it.none(Char::isISOControl) }
            return if (base == null || prices == null || id == null) null
            else BackupModel(name.trim().take(MAX_TEXT).ifBlank { base.toHttpUrlOrNull()?.host.orEmpty() },
                base, id, prices)
        }

        /** He may type the price with the digits of his Arabic keyboard. */
        private fun price(text: String): Double? =
            org.ecangi.agent.iaaa.cite.WesternDigits.of(text).trim().replace(',', '.').replace('\u066b', '.')
                .toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }

        internal fun fromJson(text: String): BackupModel? = runCatching {
            val o = JSONObject(text)
            of(o.getString("name"), o.getString("url"), o.getString("model"), o.get("input").toString(),
                o.get("output").toString())?.copy(shareAll = o.optBoolean("share"), first = o.optBoolean("first"),
                passed = o.optString("passed"), sees = o.optBoolean("sees"), stream = o.optBoolean("stream"),
                contextLimit = o.optInt("context", 0).takeIf { it >= MIN_CONTEXT_TOKENS })
        }.getOrNull()
    }
}
