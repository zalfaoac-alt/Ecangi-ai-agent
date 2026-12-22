package org.ecangi.agent.iaaa.whatsapp

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.ecangi.agent.iaaa.awaitCancellable
import org.ecangi.agent.iaaa.mcp.McpTransport
import org.json.JSONObject

/** Connect only to the owner's explicitly entered HTTPS host using the existing public-address transport policy. */
internal class WhatsAppGateway(private val client: OkHttpClient = McpTransport.defaultClient()) {
    suspend fun post(origin: String, operation: String, token: String, data: JSONObject): JSONObject {
        require(operation in setOf("search", "send", "status"))
        require(token.length in 32..200 && token.all { it in '!'..'~' })
        val url = WhatsAppGateway.origin(origin) + "/eagle/whatsapp/$operation"
        val request = Request.Builder().url(url).header("Authorization", "Bearer $token")
            .post(data.toString().toRequestBody("application/json".toMediaType())).build()
        return client.awaitCancellable(request) {
            check(it.isSuccessful) { "WhatsApp gateway refused the request" }
            val source = checkNotNull(it.body).source()
            check(!source.request(MAX_BYTES + 1)) { "WhatsApp reply too large" }
            JSONObject(source.readUtf8())
        }
    }

    companion object {
        fun origin(value: String): String {
            val uri = McpTransport.checkedUri(value.trim())
            require(uri.rawPath.isNullOrEmpty() || uri.rawPath == "/")
            return "https://" + uri.host.lowercase(java.util.Locale.ROOT).trimEnd('.')
        }

        private const val MAX_BYTES = 256L * 1024L
    }
}
