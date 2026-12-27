package org.ecangi.agent.iaaa

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import org.ecangi.agent.iaaa.selfcheck.TraceRuntime
import org.json.JSONArray
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

object ModelTransportRetry {
    /** Mobile DNS and connection failures often clear within seconds, so they get longer waits. */
    val NETWORK_DELAYS = listOf(1_000L, 3_000L, 6_000L)
    private val SHORT_DELAYS = listOf(350L, 700L)
    private val NEVER_RETRY = Regex("HTTP (400|401|402|403|404|422|429)")
    private val SERVER_ERROR = Regex("HTTP 5\\d\\d")

    /** True for failures caused by the network or a busy server, not by the request itself. */
    fun isNetwork(e: Throwable): Boolean = e is UnknownHostException || e is ConnectException ||
        e is SocketTimeoutException ||
        (e !is org.ecangi.agent.iaaa.provider.CompatibleHttpError || !e.embedded) &&
            SERVER_ERROR.containsMatchIn(e.message.orEmpty())

    /**
     * Retry transient transport errors; cancellation (Stop) and request errors are not retried.
     * Network failures wait 1 s, 3 s, 6 s; other I/O failures keep the earlier short waits.
     * Every wait is a cancellable delay, so Stop ends the request immediately.
     */
    suspend fun complete(provider: LLMProvider, messages: JSONArray, definitions: JSONArray, choice: String,
                         networkDelays: List<Long> = NETWORK_DELAYS): ModelTurn {
        val runtime = coroutineContext[TraceRuntime]
        val request = runtime?.trace?.newTransportRequest()
        var attempt = 0
        while (true) {
            if (attempt > 0) runtime?.trace?.retry()
            try {
                return org.ecangi.agent.iaaa.stream.ReplyStream.round {
                    if (request == null) provider.ask(messages, definitions, choice)
                    else withContext(TraceRuntime.RequestAttempt(request, attempt)) {
                        provider.ask(messages, definitions, choice)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                if (e is ProviderFailure.Unavailable || NEVER_RETRY.containsMatchIn(e.message.orEmpty())) throw e
                val delays = if (isNetwork(e)) networkDelays else SHORT_DELAYS
                if (attempt >= delays.size) throw e
                delay(delays[attempt])
                attempt++
            }
        }
    }
}
