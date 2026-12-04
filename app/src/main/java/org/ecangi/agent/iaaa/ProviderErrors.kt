package org.ecangi.agent.iaaa

import kotlinx.coroutines.CancellationException
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

class DeepSeekKeyMissing : IllegalArgumentException("DeepSeek API key missing")
class GeminiKeyMissing : IllegalArgumentException("Gemini Vision API key missing")
class GeminiModelUnavailable(@Suppress("UNUSED_PARAMETER") detail: String) : IOException("Image analysis model unavailable")
class GeminiBusy(val code: Int) : IOException("Gemini Vision busy (HTTP $code)")

/** One classifier for model transports. Policy can differ by operation without guessing from free-form text. */
object ProviderErrors {
    enum class Vendor(val label: String) { DEEPSEEK("DeepSeek"), GEMINI("Gemini Vision") }
    enum class Kind {
        CANCELLED, MISSING_KEY, AUTHENTICATION, PERMISSION, BILLING, RATE_LIMIT, REQUEST, MODEL_UNAVAILABLE,
        DNS, CONNECTION, TIMEOUT, TRANSPORT, SERVER, TLS, BLOCKED, EMPTY_RESPONSE, PROTOCOL, UNKNOWN
    }
    data class Failure(val kind: Kind, val vendor: Vendor? = null, val status: Int? = null)

    /** Wire adapters pass a status code. Neither a provider body nor a credential is kept in the failure. */
    class Http(val vendor: Vendor, val status: Int, val kind: Kind = httpKind(status)) :
        IOException("${vendor.label} HTTP $status")
    class InvalidResponse(val vendor: Vendor, val kind: Kind) :
        IOException("${vendor.label}: ${kind.name.lowercase(java.util.Locale.ROOT).replace('_', ' ')}") {
        init { require(kind in setOf(Kind.EMPTY_RESPONSE, Kind.PROTOCOL, Kind.BLOCKED, Kind.SERVER)) }
    }

    // Compatibility with older adapters/test doubles only. Do not infer a code from narrative exception details.
    private val legacy = Regex("^(?:(DeepSeek|Gemini Vision) )?HTTP ([1-5][0-9]{2})(?:[: ].*)?$")

    fun httpKind(code: Int): Kind = when (code) {
        401 -> Kind.AUTHENTICATION
        403 -> Kind.PERMISSION
        402 -> Kind.BILLING
        429 -> Kind.RATE_LIMIT
        404 -> Kind.MODEL_UNAVAILABLE
        408 -> Kind.TIMEOUT
        500, 502, 503, 504 -> Kind.SERVER
        else -> Kind.REQUEST
    }

    fun classify(error: Throwable): Failure = when (error) {
        is CancellationException -> Failure(Kind.CANCELLED)
        is DeepSeekKeyMissing -> Failure(Kind.MISSING_KEY, Vendor.DEEPSEEK)
        is GeminiKeyMissing -> Failure(Kind.MISSING_KEY, Vendor.GEMINI)
        is Http -> Failure(error.kind, error.vendor, error.status)
        is InvalidResponse -> Failure(error.kind, error.vendor)
        is GeminiModelUnavailable -> Failure(Kind.MODEL_UNAVAILABLE, Vendor.GEMINI, 404)
        is GeminiBusy -> Failure(httpKind(error.code), Vendor.GEMINI, error.code)
        is UnknownHostException -> Failure(Kind.DNS)
        is NoRouteToHostException, is ConnectException -> Failure(Kind.CONNECTION)
        is SSLException -> Failure(Kind.TLS)
        is InterruptedIOException -> Failure(Kind.TIMEOUT)
        is SocketException, is EOFException -> Failure(Kind.TRANSPORT)
        is IOException -> legacy.matchEntire(error.message.orEmpty())?.let { match ->
            val code = match.groupValues[2].toInt()
            val vendor = Vendor.values().firstOrNull { it.label == match.groupValues[1] }
            Failure(httpKind(code), vendor, code)
        } ?: Failure(Kind.UNKNOWN)
        else -> Failure(Kind.UNKNOWN)
    }

    /** Existing orchestration contract: these owner-actionable codes must not be swallowed as connection errors. */
    fun isCredential(error: Throwable): Boolean = classify(error).kind in setOf(
        Kind.MISSING_KEY, Kind.AUTHENTICATION, Kind.PERMISSION, Kind.BILLING, Kind.RATE_LIMIT
    )

    /** Callers may display known failures without forwarding third-party error details. */
    fun shouldSurface(error: Throwable): Boolean = classify(error).kind != Kind.UNKNOWN
}
