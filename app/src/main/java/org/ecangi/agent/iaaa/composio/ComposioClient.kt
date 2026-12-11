package org.ecangi.agent.iaaa.composio

import java.io.IOException
import okhttp3.Authenticator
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

internal class ComposioFailure(val code: ComposioError, val retryAfterSeconds: Long? = null) :
    IOException("Composio: " + code.name)

internal class ComposioClient(
    private val credential: () -> String,
    private val sessions: ComposioSessionStore,
    client: OkHttpClient = OkHttpClient()
) {
    data class Hit(val slug: String, val toolkit: String, val description: String, val schema: JSONObject, val connected: Boolean)
    data class Toolkit(val slug: String, val enabled: Boolean, val noAuth: Boolean, val connected: Boolean)
    data class Execution(val resultType: String, val data: JSONObject?)

    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).authenticator(Authenticator.NONE)
        .proxyAuthenticator(Authenticator.NONE).cache(null)
        .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
        .callTimeout(25, java.util.concurrent.TimeUnit.SECONDS).build()
    private val base = "https://backend.composio.dev/api/v3.1/tool_router/session".toHttpUrl()

    @Synchronized fun createSession(userId: String = "owner"): String {
        if (userId != "owner") throw ComposioFailure(ComposioError.PROVIDER)
        val result = call(null, null, JSONObject().put("user_id", userId)
            .put("manage_connections", JSONObject().put("enable", true))
            .put("workbench", JSONObject().put("enable", false)))
        val wb = result.optJSONObject("config")?.optJSONObject("workbench")
        if (wb?.opt("enable") != false || wb.opt("tool_execution_enabled") != false ||
            wb.opt("proxy_execution_enabled") != false || !id(result.optString("session_id"))) {
            throw ComposioFailure(ComposioError.PROVIDER)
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

    @Synchronized fun toolkits(): List<Toolkit> {
        val items = inSession("toolkits", null, repeatRead = true).optJSONArray("items")
            ?: throw ComposioFailure(ComposioError.PROVIDER)
        return (0 until minOf(items.length(), 250)).mapNotNull { i ->
            val row = items.optJSONObject(i) ?: return@mapNotNull null
            val slug = row.optString("slug").takeIf(::id) ?: return@mapNotNull null
            Toolkit(slug, row.opt("enabled") == true, row.opt("is_no_auth") == true,
                row.optJSONObject("connected_account") != null)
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

    /** Transport contract only. Production wiring must separately prove policy and consent. */
    @Synchronized fun execute(slug: String, arguments: JSONObject): Execution {
        if (!id(slug) || arguments.toString().length > 16_000) throw ComposioFailure(ComposioError.PROVIDER)
        val result = inSession("execute", JSONObject().put("tool_slug", slug).put("arguments", arguments), repeatRead = false)
        val data = result.optJSONObject("data")
        if (result.opt("result_type") != "completed" || !result.isNull("error") ||
            result.opt("success") == false || data == null || data.opt("successful") == false ||
            data.opt("success") == false || !data.isNull("error") || !result.isNull("instant_charge"))
            throw ComposioFailure(ComposioError.PROVIDER)
        return Execution("completed", data)
    }

    private fun inSession(path: String, body: JSONObject?, repeatRead: Boolean): JSONObject {
        val session = sessions.read()?.takeIf(::id) ?: createSession()
        return try {
            call(session, path, body)
        } catch (e: ComposioFailure) {
            if (e.code != ComposioError.NOT_FOUND) throw e
            sessions.write(null)
            if (!repeatRead) throw e
            call(createSession(), path, body)
        }
    }

    private fun call(session: String?, operation: String?, body: JSONObject?): JSONObject {
        val key = credential()
        if (key.isBlank() || key.length > 512 || key.any { it.code !in 33..126 })
            throw ComposioFailure(ComposioError.AUTH)
        val url = base.newBuilder().apply {
            if (session != null) addPathSegment(session)
            if (operation != null) addPathSegment(operation)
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
                    throw ComposioFailure(code, response.header("Retry-After")?.toLongOrNull()?.takeIf { it >= 0 })
                }
                val raw = response.peekBody(MAX_HTTP + 1).bytes()
                if (raw.size > MAX_HTTP) throw ComposioFailure(ComposioError.PROVIDER)
                JSONObject(raw.toString(Charsets.UTF_8))
            }
        } catch (e: ComposioFailure) {
            throw e
        } catch (_: IOException) {
            throw ComposioFailure(ComposioError.NETWORK)
        } catch (_: JSONException) {
            throw ComposioFailure(ComposioError.PROVIDER)
        }
    }

    companion object {
        private val JSON_TYPE = "application/json".toMediaType()
        private const val MAX_HTTP = 1_048_576L
        internal fun id(s: String) = s.matches(Regex("[A-Za-z0-9_-]{1,120}"))
    }
}
