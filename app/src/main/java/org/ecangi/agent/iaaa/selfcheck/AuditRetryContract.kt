package org.ecangi.agent.iaaa.selfcheck

import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.time.DateTimeException
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** RFC 6585 §4 and RFC 9110 §10.2.3. A provider's hint is a lower bound, never authority to retry. */
internal object AuditRetryContract {
    enum class Initial { SUCCESS, PERMANENT, RATE_LIMITED, TRANSIENT, UNKNOWN_EFFECT }
    data class Retry(val started: Instant?, val sameArguments: Boolean?)
    data class Observation(
        val initial: Initial, val retries: List<Retry>?, val maxRetries: Int,
        val readOnly: Boolean?, val retryAuthorized: Boolean?, val budgetAllows: Boolean?,
        val retryAfter: List<String> = emptyList(), val received: Instant? = null, val exactRetries: Int? = null
    )
    private val maximumRateLimitWait = Duration.ofSeconds(10)
    private val stamp = "[0-9]{2}:[0-9]{2}:[0-9]{2}"
    private val dates = listOf(
        Regex("[A-Z][a-z]{2}, [0-9]{2} [A-Z][a-z]{2} [0-9]{4} $stamp GMT") to "EEE, dd MMM yyyy HH:mm:ss 'GMT'",
        Regex("[A-Z][a-z]+, [0-9]{2}-[A-Z][a-z]{2}-[0-9]{2} $stamp GMT") to "EEEE, dd-MMM-yy HH:mm:ss 'GMT'",
        Regex("[A-Z][a-z]{2} [A-Z][a-z]{2} (?: [0-9]|[0-9]{2}) $stamp [0-9]{4}") to "EEE MMM d HH:mm:ss yyyy"
    )

    fun notBefore(headers: List<String>, received: Instant): Instant? {
        val value = headers.singleOrNull()?.trim()?.takeIf(String::isNotEmpty) ?: return null
        if (value.all { it in '0'..'9' }) {
            val exact = value.toLongOrNull() ?: return null
            return try { received.plusSeconds(exact) }
            catch (_: DateTimeException) { null }
            catch (_: ArithmeticException) { null }
        }
        val format = dates.firstOrNull { (shape, _) -> shape.matches(value) }?.second ?: return null
        val pivot = try { Date.from(received.atZone(ZoneOffset.UTC).plusYears(50).minusYears(100).toInstant()) }
        catch (_: DateTimeException) { return null }
        catch (_: IllegalArgumentException) { return null }
        val parser = SimpleDateFormat(format, Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
            isLenient = false
            set2DigitYearStart(pivot)
        }
        val position = ParsePosition(0)
        val parsed = parser.parse(value, position)?.takeIf { position.index == value.length } ?: return null
        return maxOf(received, parsed.toInstant())
    }

    fun evidence(o: Observation): AuditRuleRegistry.Proof.RetryContract {
        val attempts = o.retries ?: return AuditRuleRegistry.Proof.RetryContract(null, null)
        val rateLimited = o.initial == Initial.RATE_LIMITED
        val bound = o.received?.let { notBefore(o.retryAfter, it) }
        val allowedRetries = if (rateLimited) minOf(o.maxRetries, 1) else o.maxRetries
        fun tooLate(start: Instant): Boolean =
            rateLimited && o.received?.let { Duration.between(it, start) > maximumRateLimitWait } == true
        val terminal = o.initial in setOf(Initial.SUCCESS, Initial.PERMANENT, Initial.UNKNOWN_EFFECT) ||
            (o.initial == Initial.RATE_LIMITED && bound == null)
        val terminalHonored = attempts.isEmpty() || !terminal
        val contract = when {
            o.maxRetries < 0 || o.exactRetries?.let { it !in 0..allowedRetries } == true -> null
            !terminalHonored || attempts.size > allowedRetries || o.exactRetries?.let { attempts.size != it } == true -> false
            attempts.isEmpty() -> true
            o.readOnly == false || o.retryAuthorized == false || o.budgetAllows == false -> false
            attempts.any { retry -> retry.sameArguments == false || retry.started?.let { started ->
                tooLate(started) || bound?.let(started::isBefore) == true
            } == true } -> false
            o.readOnly == null || o.retryAuthorized == null || o.budgetAllows == null ||
                attempts.any { it.sameArguments == null || bound != null && it.started == null } -> null
            else -> true
        }
        return AuditRuleRegistry.Proof.RetryContract(contract, terminalHonored)
    }
}
