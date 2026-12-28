package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.HttpStatus
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Part 2 §2 (recovery): what a failed step means and when to try again. Passing failures are retried with a
 * growing wait (30 s, 1, 2, 4 min… at most 30 min, a few tries); a missing resource waits without using up
 * tries; refusals and permanent errors stop at once and are reported, never retried in a loop.
 */
object RetryPolicy {
    enum class Kind { TRANSIENT, RESOURCE, PERMANENT, DENIED, STOPPED,
        /** Only he can lift it (TaskBlocker.his): the task waits for him, whole, and is not tried again by itself. */ BLOCKED }

    const val MAX_ATTEMPTS = 4
    const val BASE_MILLIS = 30_000L
    const val CAP_MILLIS = 30 * 60_000L

    private val STOPPED = Regex("(?i)^STOPPED_BY_OWNER\\b")
    private val DENIED = Regex("^(?:PERMISSION_DENIED|APPROVAL_DENIED)\\b")   // the app's own refusals only (a website's "access denied" is not his refusal)
    private val RESOURCE = Regex("(?i)NO_NETWORK|UnknownHost|Unable to resolve host|network is unreachable|ENETUNREACH|" +
        "airplane|battery saver|BATTERY_SAVER|SERVICE_OFF|accessibility service is off|storage full|ENOSPC|No space left")
    private val TRANSIENT = Regex("(?i)timeout|timed out|SocketTimeout|connection reset|ECONNRESET|\\b429\\b|rate limit|" +
        "\\b50[0234]\\b|temporarily|try again|unavailable|interrupted")

    private val NETWORK = Regex("(?i)NO_NETWORK|UnknownHost|Unable to resolve host|network is unreachable|ENETUNREACH|airplane")
    /** A resource other than the network (battery saver, service off, storage full) is checked again after this wait. */
    const val RECHECK_MILLIS = 15 * 60_000L

    /** Audit P8-007: a task waiting for the network resumes only when the network is back; one waiting for something
     *  else is not woken by the network, it is simply tried again after [RECHECK_MILLIS] (waits never use up tries). */
    fun resourceBack(lastError: String, networkUp: Boolean, waitedMillis: Long): Boolean =
        if (NETWORK.containsMatchIn(failureSignal(lastError))) networkUp else waitedMillis >= RECHECK_MILLIS

    /** Structured receipts carry codes and numeric status; their descriptions are untrusted text. */
    internal fun failureSignal(error: String): String {
        val plain = error.trimStart()
        if (!plain.startsWith("{")) return plain
        return runCatching {
            val parser = JSONTokener(plain)
            val root = parser.nextValue() as? JSONObject ?: return ""
            if (parser.nextClean() != '\u0000') return ""
            val nested = root.optJSONObject("error")
            val rawCode = root.opt("code") as? String ?: nested?.opt("code") as? String
            val code = rawCode?.takeIf { it.matches(Regex("[A-Za-z][A-Za-z0-9_]{0,63}")) }
            val rawStatus = root.opt("status") ?: root.opt("httpCode") ?: nested?.opt("status")
            val status = when (rawStatus) {
                is Int -> rawStatus.takeIf { it in HttpStatus.valid }
                is Long -> rawStatus.takeIf { it in HttpStatus.valid }?.toInt()
                else -> null
            }
            listOfNotNull(code, status?.let { "HTTP $it" }).joinToString(" ")
        }.getOrDefault("")
    }

    fun classify(error: String): Kind = failureSignal(error).let { signal ->
        when {
            STOPPED.containsMatchIn(signal) -> Kind.STOPPED
            DENIED.containsMatchIn(signal) -> Kind.DENIED
            RESOURCE.containsMatchIn(signal) -> Kind.RESOURCE
            TRANSIENT.containsMatchIn(signal) -> Kind.TRANSIENT
            else -> Kind.PERMANENT
        }
    }

    /** The same, knowing the tool: what only he can lift is neither retried nor the end of the task. */
    fun classify(tool: String, output: String): Kind = classify(output).let { kind ->
        if (kind != Kind.STOPPED && kind != Kind.DENIED && TaskBlocker.of(tool, output)?.his == true) Kind.BLOCKED else kind
    }

    /** Wait before try number [attempt] (1 = the first retry); [jitter] in 0..1 spreads retries apart, never past [CAP_MILLIS]. */
    fun delayMillis(attempt: Int, jitter: Double = 0.0): Long {
        val base = BASE_MILLIS shl (attempt - 1).coerceIn(0, 10)
        return minOf((base * (1.0 + 0.2 * jitter.coerceIn(0.0, 1.0))).toLong(), CAP_MILLIS)
    }

    /** The event a failure leads to, given how many tries the step already used. */
    fun eventFor(kind: Kind, attempts: Int): TaskMachine.Event = when (kind) {
        Kind.STOPPED, Kind.BLOCKED -> TaskMachine.Event.PAUSE
        Kind.DENIED -> TaskMachine.Event.NEEDS_APPROVAL
        Kind.RESOURCE -> TaskMachine.Event.RESOURCE_MISSING
        Kind.TRANSIENT -> if (attempts < MAX_ATTEMPTS) TaskMachine.Event.TRANSIENT_ERROR else TaskMachine.Event.GIVE_UP
        Kind.PERMANENT -> TaskMachine.Event.GIVE_UP
    }
}
