package org.ecangi.agent.iaaa.composio

import java.io.IOException
import okhttp3.Authenticator
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal interface ComposioSessionStore {
    fun read(): String?
    fun write(id: String?)
}

internal enum class ComposioError { AUTH, NOT_FOUND, RATE_LIMIT, PROVIDER, NETWORK }

internal class ComposioFailure(val code: ComposioError, val retryAfterSeconds: Long? = null,
                               val charge: JSONObject? = null, val outcome: String? = null,
                               val httpStatus: Int? = null, val diagnostic: String? = null) :
    IOException("Composio: " + code.name) {
    /** True when the network call ended because it timed out, not because the owner cancelled it. */
    var timedOut: Boolean = false
        private set

    companion object {
        fun network(timedOut: Boolean): ComposioFailure =
            ComposioFailure(ComposioError.NETWORK).also { it.timedOut = timedOut }
    }
}

internal class ComposioClient(
    private val credential: () -> String,
    private val sessions: ComposioSessionStore,
    client: OkHttpClient = OkHttpClient()
) {
    data class Hit(val slug: String, val toolkit: String, val description: String, val schema: JSONObject,
        val connected: Boolean)
    data class Toolkit(val slug: String, val enabled: Boolean, val noAuth: Boolean, val connected: Boolean,
                       val connectionStatus: String = if (connected) "connected" else "not_connected")
    data class Execution(val resultType: String, val data: JSONObject?, val charge: JSONObject? = null)
    data class Account(val id: String, val label: String)
    data class Reviewed(val session: String, val slug: String, val toolkit: String, val action: String,
                        val tier: ComposioGate.Tier, val accounts: List<Account>, val version: String,
                        val showsChargeWarning: Boolean, val attachmentFields: Set<String> = emptySet())

    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).authenticator(Authenticator.NONE)
        .proxyAuthenticator(Authenticator.NONE).cache(null)
        .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
        .callTimeout(25, java.util.concurrent.TimeUnit.SECONDS).build()
    private val api = "https://backend.composio.dev/api/v3.1".toHttpUrl()
    private val base = api.newBuilder().addPathSegment("tool_router").addPathSegment("session").build()
    @Synchronized fun createSession(userId: String = "owner"): String {
        if (userId != "owner") throw ComposioFailure(ComposioError.PROVIDER)
        val result = call(null, null, JSONObject().put("user_id", userId)
            .put("manage_connections", JSONObject().put("enable", true))
            .put("workbench", JSONObject().put("enable", false)
                .put("enable_tool_execution", false).put("enable_proxy_execution", false))
            .put("proxy_execute", JSONObject().put("enable", false))
            .put("multi_account", JSONObject().put("enable", true).put("require_explicit_selection", true))
            .put("instant", JSONObject().put("return_prices_in_search", true).put("return_instant_charge", true)))
        val wb = result.optJSONObject("config")?.optJSONObject("workbench")
        if (wb?.opt("enable") != false || wb.opt("tool_execution_enabled") != false ||
            wb.opt("proxy_execution_enabled") != false || !id(result.optString("session_id"))) {
            throw ComposioFailure(ComposioError.PROVIDER, diagnostic = "SESSION_CONFIG_UNCONFIRMED")
        }
        return result.getString("session_id").also(sessions::write)
    }
    @Synchronized fun search(useCase: String): List<Hit> {
        if (useCase.length !in 2..200) throw ComposioFailure(ComposioError.PROVIDER)
        val body = JSONObject().put("queries", JSONArray().put(JSONObject().put("use_case", useCase)))
        val result = inSession("search", body, repeatRead = true)
        if (result.opt("success") != true || !result.isNull("error")) throw ComposioFailure(ComposioError.PROVIDER)
        val statuses = result.optJSONArray("toolkit_connection_statuses") ?: JSONArray()
        val connected = (0 until statuses.length()).mapNotNull { statuses.optJSONObject(it) }
            .mapNotNull { row -> row.optString("toolkit").takeIf { row.opt("has_active_connection") == true } }.toSet()
        val schemas = result.optJSONObject("tool_schemas") ?: throw ComposioFailure(ComposioError.PROVIDER)
        return schemas.keys().asSequence().take(100).mapNotNull { key ->
            val row = schemas.optJSONObject(key) ?: return@mapNotNull null
            val toolkit = row.optString("toolkit")
            val slug = row.optString("tool_slug")
            val schema = row.optJSONObject("input_schema") ?: return@mapNotNull null
            if (key != slug || !id(slug) || !id(toolkit) || schema.opt("type") != "object" ||
                schema.toString().length > 8_000) return@mapNotNull null
            Hit(slug, toolkit, row.optString("description").take(500), schema, toolkit in connected)
        }.take(20).toList()
    }
    @Synchronized fun toolkits(toolkit: String? = null): List<Toolkit> {
        if (toolkit != null && !id(toolkit)) throw ComposioFailure(ComposioError.PROVIDER)
        val items = inSession("toolkits", null, repeatRead = true, toolkitFilter = toolkit).optJSONArray("items")
            ?: throw ComposioFailure(ComposioError.PROVIDER)
        return (0 until minOf(items.length(), 250)).mapNotNull { i ->
            val row = items.optJSONObject(i) ?: return@mapNotNull null
            val slug = row.optString("slug").takeIf(::id) ?: return@mapNotNull null
            val enabled = row.opt("enabled") == true
            val noAuth = row.opt("is_no_auth") == true
            val account = row.optJSONObject("connected_account")
            val connection = when {
                !enabled -> "unavailable"
                noAuth -> "not_required"
                account?.opt("is_disabled") == true -> "not_connected"
                account?.opt("status") == "ACTIVE" -> "connected"
                account?.opt("status") in setOf("INITIATED", "INITIALIZING") -> "pending"
                account?.opt("status") in setOf("FAILED", "EXPIRED", "INACTIVE", "REVOKED") -> "not_connected"
                row.has("connected_account") && row.isNull("connected_account") -> "not_connected"
                else -> "unknown"
            }
            Toolkit(slug, enabled, noAuth, connection == "connected", connection)
        }
    }
    @Synchronized fun link(toolkit: String): String {
        if (!id(toolkit)) throw ComposioFailure(ComposioError.PROVIDER)
        val result = inSession("link", JSONObject().put("toolkit", toolkit), repeatRead = false)
        val url = result.optString("redirect_url").takeIf { it.length <= 2048 }?.toHttpUrlOrNull()
        if (url == null || !url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty())
            throw ComposioFailure(ComposioError.PROVIDER)
        // The HTTP client never opens this address or sends credentials to it.
        return url.toString()
    }

    /** Only first-party catalog identifiers become path segments. Never use a URL from a model or tool result. */
    private fun lookup(path: String, id: String? = null, query: Map<String, String> = emptyMap()): JSONObject =
        call(null, null, null, api.newBuilder().addPathSegment(path).apply {
                if (id != null) addPathSegment(id)
                query.forEach { (name, value) -> addQueryParameter(name, value) }
            }.build())
    private fun categoryIds(catalog: JSONObject): Set<String> {
        val entries = catalog.optJSONObject("meta")?.optJSONArray("categories")
        return (0 until (entries?.length() ?: 0)).mapNotNull { i ->
            entries?.optJSONObject(i)?.optString("slug")?.takeIf(::id)
        }.toSet()
    }

    private fun topFailed(type: String, result: JSONObject): Boolean =
        type != "completed" || !result.isNull("error") || result.opt("success") == false

    private fun dataFailed(data: JSONObject?): Boolean =
        data?.opt("successful") == false || data?.opt("success") == false || data?.isNull("error") == false

    @Synchronized fun review(slug: String, allowSessionChanges: Boolean = true): Reviewed {
        val heldSession = sessions.read()?.takeIf(::id)
        if (!allowSessionChanges && heldSession == null) throw ComposioFailure(ComposioError.NOT_FOUND)
        if (!id(slug) || slug.startsWith("COMPOSIO_", true)) throw ComposioFailure(ComposioError.NOT_FOUND)
        val tool = lookup("tools", slug, mapOf("include_pricing" to "true"))
        val toolkit = tool.optJSONObject("toolkit")?.optString("slug").orEmpty()
        if (tool.opt("slug") != slug || !id(toolkit) || tool.opt("is_deprecated") == true)
            throw ComposioFailure(ComposioError.NOT_FOUND)
        val catalog = lookup("toolkits", toolkit)
        if (catalog.opt("slug") != toolkit || catalog.opt("type") != "native" ||
            catalog.opt("toolkit_type") != "api" || catalog.opt("enabled") != true)
            throw ComposioFailure(ComposioError.NOT_FOUND)
        val categories = categoryIds(catalog)
        val accounts = lookup("connected_accounts", query = mapOf("toolkit_slugs" to toolkit,
            "user_ids" to "owner", "statuses" to "ACTIVE", "limit" to "25"))
        if (!accounts.isNull("next_cursor") && accounts.optString("next_cursor").isNotEmpty())
            throw ComposioFailure(ComposioError.PROVIDER)
        val items = accounts.optJSONArray("items") ?: throw ComposioFailure(ComposioError.PROVIDER)
        if (items.length() > 25) throw ComposioFailure(ComposioError.PROVIDER)
        val choices = (0 until items.length()).mapNotNull { i ->
            val row = items.optJSONObject(i) ?: return@mapNotNull null
            if (row.opt("user_id") != "owner" || row.opt("status") != "ACTIVE" ||
                row.opt("is_disabled") != false || row.optJSONObject("toolkit")?.opt("slug") != toolkit) return@mapNotNull null
            // The server account list returns ca_ IDs as well as documented coup_ IDs.
            val account = row.optString("id").takeIf {
                id(it) && ((it.startsWith("ca_") && it.length > 3) || (it.startsWith("coup_") && it.length > 5))
            } ?: return@mapNotNull null
            val label = row.optString("alias").filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }.take(80)
            Account(account, label.ifBlank { account })
        }
        if (choices.isEmpty() || choices.map { it.id }.distinct().size != choices.size)
            throw ComposioFailure(ComposioError.NOT_FOUND)
        var session = heldSession ?: createSession()
        val config = try { call(session, null, null) } catch (e: ComposioFailure) {
            if (e.code != ComposioError.NOT_FOUND || !allowSessionChanges) throw e
            sessions.write(null)
            session = createSession()
            call(session, null, null)
        }.optJSONObject("config")
        val multi = config?.optJSONObject("multi_account")
        val workbench = config?.optJSONObject("workbench")
        if (multi?.opt("enable") != true || multi.opt("require_explicit_selection") != true ||
            workbench?.opt("enable") != false || workbench.opt("tool_execution_enabled") != false ||
            workbench.opt("proxy_execution_enabled") != false) {
            if (allowSessionChanges) sessions.write(null)
            throw ComposioFailure(ComposioError.PROVIDER)
        }
        val action = tool.optString("human_description").ifBlank { tool.optString("name") }
            .ifBlank { slug.substringAfter('_').replace('_', ' ').lowercase(java.util.Locale.ROOT) }
        if (action.length > 1_000 || action.any { Character.getType(it) == Character.FORMAT.toInt() })
            throw ComposioFailure(ComposioError.PROVIDER)
        val version = tool.optString("version").takeIf(::id) ?: throw ComposioFailure(ComposioError.PROVIDER)
        return Reviewed(session, slug, toolkit, action, ComposioGate.effectiveTier(toolkit, slug,
            ComposioGate.tier(tool, categories)), choices, version,
            ComposioGate.showsChargeWarning(tool, categories),
            if (slug in setOf(GmailAttachmentRequest.SLUG, GmailWriteIntent.REPLY_SLUG))
                tool.optJSONObject("input_parameters")?.optJSONObject("properties")?.keys()?.asSequence()?.toSet().orEmpty()
            else emptySet())
    }
    @Synchronized fun execute(review: Reviewed, account: String, arguments: JSONObject,
                              allowSessionChanges: Boolean = true, mayRetry: () -> Boolean = { true }): Execution {
        if (review.session != sessions.read() || review.accounts.none { it.id == account } ||
            review.tier == ComposioGate.Tier.HUMAN_ONLY) throw ComposioFailure(ComposioError.PROVIDER)
        val body = payload(review.slug, JSONObject(arguments.toString())).put("account", account)
        fun attempt(): Execution = try { parsedExecution(call(review.session, "execute",
            body)) } catch (e: ComposioFailure) {
            if (e.code == ComposioError.NOT_FOUND && allowSessionChanges) sessions.write(null)
            throw e
        }
        return try { attempt() } catch (first: ComposioFailure) {
            if (!allowSessionChanges || !ComposioReadRetry.eligible(review, first) ||
                !mayRetry() || review.session != sessions.read()) throw first
            attempt()
        }
    }

    /** Legacy transport fixture. Runtime calls use the account-bound overload above. */
    @Synchronized fun execute(slug: String, arguments: JSONObject): Execution =
        parsedExecution(inSession("execute", payload(slug, arguments), repeatRead = false))
    private fun payload(slug: String, arguments: JSONObject): JSONObject {
        if (!id(slug) || arguments.toString().length > 16_000) throw ComposioFailure(ComposioError.PROVIDER)
        return JSONObject().put("tool_slug", slug).put("arguments", arguments)
    }
    private fun parsedExecution(result: JSONObject): Execution {
        val charge = if (result.isNull("instant_charge")) null else JSONObject().apply {
            val row = result.optJSONObject("instant_charge")
            val amount = (row?.opt("amount") as? String)?.takeIf { it.matches(Regex("[0-9]{1,12}(\\.[0-9]{1,12})?")) }
            val currency = (row?.opt("currency") as? String)?.takeIf { it.matches(Regex("[A-Z]{3}")) }
            put("reported", true)
            if (amount != null && currency != null) put("amount", amount).put("currency", currency)
        }
        val type = result.optString("result_type")
        val data = result.optJSONObject("data")
        if (topFailed(type, result) || dataFailed(data))
            throw ComposioFailure(ComposioError.PROVIDER, charge = charge,
                outcome = type.takeIf { it in setOf("failed", "blocked", "input_required") })
        return Execution(type, data, charge)
    }
    private fun inSession(path: String, body: JSONObject?, repeatRead: Boolean,
        toolkitFilter: String? = null): JSONObject {
        val session = sessions.read()?.takeIf(::id) ?: createSession()
        return try {
            call(session, path, body, toolkitFilter = toolkitFilter)
        } catch (e: ComposioFailure) {
            if (e.code != ComposioError.NOT_FOUND) throw e
            sessions.write(null)
            if (!repeatRead) throw e
            call(createSession(), path, body, toolkitFilter = toolkitFilter)
        }
    }
    private fun call(session: String?, operation: String?, body: JSONObject?, endpoint: HttpUrl? = null,
                     toolkitFilter: String? = null): JSONObject {
        val key = credential()
        if (key.isBlank() || key.length > 512 || key.any { it.code !in 33..126 })
            throw ComposioFailure(ComposioError.AUTH)
        val url = endpoint ?: base.newBuilder().apply {
            if (session != null) addPathSegment(session)
            if (operation != null) addPathSegment(operation)
            if (toolkitFilter != null) addQueryParameter("toolkits", toolkitFilter)
        }.build()
        val builder = Request.Builder().url(url).header("x-api-key", key)
        if (body != null) {
            val payload = body.toString().toRequestBody(JSON_TYPE)
            builder.post(object : RequestBody() {
                override fun contentType() = payload.contentType()
                override fun contentLength() = payload.contentLength()
                override fun isOneShot() = true
                override fun writeTo(sink: BufferedSink) = payload.writeTo(sink)
            })
        }
        return try {
            http.newCall(builder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    val code = when (response.code) {
                        401 -> ComposioError.AUTH
                        404 -> ComposioError.NOT_FOUND
                        429 -> ComposioError.RATE_LIMIT
                        else -> ComposioError.PROVIDER
                    }
                    throw ComposioFailure(code, response.header("Retry-After")?.toLongOrNull()?.takeIf { it >= 0 },
                        httpStatus = response.code)
                }
                val raw = response.peekBody(MAX_HTTP + 1).bytes()
                if (raw.size > MAX_HTTP) throw ComposioFailure(ComposioError.PROVIDER)
                JSONObject(raw.toString(Charsets.UTF_8))
            }
        } catch (e: ComposioFailure) {
            throw e
        } catch (_: java.io.InterruptedIOException) {
            throw ComposioFailure.network(timedOut = !Thread.currentThread().isInterrupted)
        } catch (_: IOException) {
            throw ComposioFailure.network(timedOut = false)
        } catch (_: JSONException) {
            throw ComposioFailure(ComposioError.PROVIDER)
        }
    }
    internal fun stageReplyFile(file: GmailAttachmentFiles.Snapshot): JSONObject = ComposioAttachmentTransport.stage(http,
        call(null, null, JSONObject().put("toolkit_slug", "gmail").put("tool_slug", GmailWriteIntent.REPLY_SLUG)
            .put("filename", file.name).put("mimetype", file.mime).put("md5", file.md5),
            api.newBuilder().addPathSegments("files/upload/request").build()), file)
    internal fun downloadAttachment(data: JSONObject?, part: GmailAttachmentRequest.Part) =
        ComposioAttachmentTransport.download(http, data, part)
    internal fun grantScope() = ComposioKey.scope(credential())
    companion object {
        private val JSON_TYPE = "application/json".toMediaType()
        private const val MAX_HTTP = 1_048_576L
        internal fun id(s: String) = s.matches(Regex("[A-Za-z0-9_-]{1,120}"))
    }
}
