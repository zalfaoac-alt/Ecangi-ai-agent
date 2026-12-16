package org.ecangi.agent.cleanv2.live

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

internal interface LiveVoiceLink {
    val events: ReceiveChannel<LiveSocketEvent>
    fun send(message: String): Boolean
    fun close(graceful: Boolean)
}
internal sealed interface LiveSocketEvent {
    data object Open : LiveSocketEvent
    class Message(val value: String) : LiveSocketEvent
    data class Fault(val error: LiveError) : LiveSocketEvent
}

internal object LiveVoiceSocket {
    // Dedicated client: no interceptors, redirects, retries, wire logging or URL telemetry.
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).build()
    internal const val URL = "https://generativelanguage.googleapis.com/ws/" +
        "google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    fun connect(credential: String): LiveVoiceLink {
        val request = Request.Builder().url(URL.toHttpUrl().newBuilder().addQueryParameter("key", credential).build()).build()
        return open(request)
    }

    /** Reuses the same WebSocket, error mapping and redirect policy in loopback tests. */
    internal fun open(request: Request): LiveVoiceLink {
        val queue = Channel<LiveSocketEvent>(64)
        val socket = client.newWebSocket(request, object : WebSocketListener() {
            private fun emit(webSocket: WebSocket, event: LiveSocketEvent) {
                if (queue.trySend(event).isFailure) {
                    queue.close()
                    webSocket.cancel()
                }
            }
            override fun onOpen(webSocket: WebSocket, response: Response) = emit(webSocket, LiveSocketEvent.Open)
            override fun onMessage(webSocket: WebSocket, text: String) = emit(webSocket, LiveSocketEvent.Message(text))
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = onMessage(webSocket, bytes.utf8())
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                val error = when {
                    code == 1008 && reason == "Session closed due to client inactivity." -> LiveError.IDLE
                    code == 1008 -> LiveError.CONFIG
                    else -> LiveError.NETWORK
                }
                emit(webSocket, LiveSocketEvent.Fault(error))
                webSocket.close(1000, null)
                queue.close()
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                emit(webSocket, LiveSocketEvent.Fault(response?.code?.let { LiveVoicePolicy.status(it) } ?: LiveError.NETWORK))
                queue.close() // Never retain or surface an exception, URL or raw server error.
            }
        })
        return object : LiveVoiceLink {
            override val events = queue
            override fun send(message: String) = socket.send(message)
            override fun close(graceful: Boolean) {
                queue.cancel()
                if (!graceful || !socket.close(1000, null)) socket.cancel()
            }
        }
    }
}
