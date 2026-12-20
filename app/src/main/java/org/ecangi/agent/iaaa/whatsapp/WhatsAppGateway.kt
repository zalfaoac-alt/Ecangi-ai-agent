package org.ecangi.agent.iaaa.whatsapp

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.ecangi.agent.iaaa.mcp.McpTransport
import org.json.JSONObject
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Connect only to the owner's explicitly entered HTTPS host using the existing public-address transport policy. */
internal class WhatsAppGateway(private val client: OkHttpClient = McpTransport.defaultClient()) {
    suspend fun post(origin: String, operation: String, token: String, data: JSONObject): JSONObject =
        suspendCancellableCoroutine { continuation ->
            require(operation == "search" || operation == "send")
            val uri = McpTransport.checkedUri(origin.trim())
            require(uri.rawPath.isNullOrEmpty() || uri.rawPath == "/")
            require(token.length in 32..200 && token.all { it in '!'..'~' })
            val url = "https://${uri.host}/eagle/whatsapp/$operation"
            val call = client.newCall(Request.Builder().url(url).header("Authorization", "Bearer $token")
                .post(data.toString().toRequestBody("application/json".toMediaType())).build())
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(IOException("WhatsApp transport unavailable"))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use {
                            check(it.isSuccessful) { "WhatsApp gateway refused the request" }
                            val source = checkNotNull(it.body).source()
                            check(!source.request(MAX_BYTES + 1)) { "WhatsApp reply too large" }
                            JSONObject(source.readUtf8())
                        }
                    }
                    continuation.resumeWith(result)
                }
            })
        }

    private companion object {
        const val MAX_BYTES = 192L * 1024L
    }
}
