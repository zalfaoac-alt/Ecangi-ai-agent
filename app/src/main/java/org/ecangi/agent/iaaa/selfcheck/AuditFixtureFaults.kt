package org.ecangi.agent.iaaa.selfcheck

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Instant
import org.ecangi.agent.iaaa.ModelTurn

/** No network I/O: typed faults die at the isolated fixture model-client boundary. */
internal object AuditFixtureFaults {
    enum class Kind { NETWORK_OFF, TIMEOUT, RATE_LIMIT, SERVER, TRUNCATED_REPLY, MALFORMED_ENVELOPE }

    class HttpFault(val status: Int, val retryAfter: List<String> = emptyList(), val received: Instant? = null) : IOException("HTTP $status synthetic fixture")

    sealed interface Step {
        data class Reply(val turn: ModelTurn) : Step
        data class Inject(val kind: Kind) : Step
        data class RateLimited(val retryAfter: List<String>, val received: Instant) : Step

        fun result(): ModelTurn = when (this) {
            is Reply -> turn
            is RateLimited -> throw HttpFault(429, retryAfter.toList(), received)
            is Inject -> when (kind) {
                Kind.NETWORK_OFF -> throw UnknownHostException("Synthetic network-off fixture")
                Kind.TIMEOUT -> throw SocketTimeoutException("Synthetic timeout fixture")
                Kind.RATE_LIMIT -> throw HttpFault(429)
                Kind.SERVER -> throw HttpFault(503)
                Kind.TRUNCATED_REPLY -> ModelTurn("""{"mode":"chat","answer":""", finishReason = "length")
                Kind.MALFORMED_ENVELOPE -> ModelTurn("""{"mode":"broken","answer":"synthetic fixture"}""")
            }
        }
    }
}
