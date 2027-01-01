package org.ecangi.agent.iaaa.provider

import org.ecangi.agent.iaaa.ProviderFailure
import org.json.JSONObject
import java.io.IOException

private const val HTTP_BAD_REQUEST = 400
private const val HTTP_FORBIDDEN = 403
private const val HTTP_LEGAL_RESTRICTION = 451
private const val HTTP_NOT_FOUND = 404
private const val HTTP_PAYMENT_REQUIRED = 402
private const val HTTP_RATE_LIMIT = 429
private const val HTTP_UNAUTHORIZED = 401
private const val HTTP_UNPROCESSABLE = 422
private const val REDIRECT_FIRST = 300
private const val REDIRECT_LAST = 399
private const val HTTP_UNAVAILABLE = 503
private const val SERVER_ERROR_FIRST = 500
private const val SERVER_ERROR_LAST = 599

/** Provider-owned failure metadata only. Never show the remote error body, which can echo keys or private prompts. */
class CompatibleHttpError(val code: Int, val definiteQuotaRejection: Boolean = false,
                          val dailyQuotaExhausted: Boolean = false,
                          val definiteRejected: Boolean = false,
                          /** Found inside a successful reply: the request ran, and may have cost something. */
                          val embedded: Boolean = false) : IOException("Backup HTTP $code") {
    /** The service itself answered that it is out of order; not a lost connection, not an error inside a reply. */
    val serviceDown: Boolean get() = !embedded && kind == Kind.SERVER

    /** Refused before it ran. Anything else, an outage included, may have been charged. */
    val costNothing: Boolean get() = !embedded && (kind == Kind.REDIRECT || code in DEFINITE_REJECTIONS)

    enum class Kind { AUTHENTICATION, BALANCE, MODEL_NOT_FOUND, RATE_LIMIT, REQUEST, SERVER, REDIRECT, OTHER }
    val kind: Kind get() = when (code) {
        HTTP_UNAUTHORIZED -> Kind.AUTHENTICATION
        HTTP_PAYMENT_REQUIRED -> Kind.BALANCE
        HTTP_NOT_FOUND -> Kind.MODEL_NOT_FOUND
        HTTP_RATE_LIMIT -> Kind.RATE_LIMIT
        HTTP_BAD_REQUEST, HTTP_UNPROCESSABLE -> Kind.REQUEST
        in SERVER_ERROR_FIRST..SERVER_ERROR_LAST -> Kind.SERVER
        in REDIRECT_FIRST..REDIRECT_LAST -> Kind.REDIRECT
        else -> Kind.OTHER
    }

    companion object {
        /** Answers with which a service refuses a request before running it. */
        internal val DEFINITE_REJECTIONS = setOf(400, 401, 402, 403, 404, 405, 413, 415, 422, 429, 451)
    }
}

/** Terminal: never retry or switch providers to get around a refusal. 403 can mean authorization OR policy. */
class CompatibleRefusal(val code: Int? = null) :
    ProviderFailure.Unavailable(code?.let { "Backup HTTP $it" } ?: "Backup provider refused this response")

private val refusalCategories = setOf("content_filter", "content_policy_violation", "safety_violation")
private fun policyCode(value: Any?): Boolean = value?.toString()?.lowercase(java.util.Locale.ROOT) in refusalCategories
private fun httpCode(value: Any?): Int? = value?.toString()?.toIntOrNull()?.takeIf {
    it in HTTP_BAD_REQUEST..SERVER_ERROR_LAST }

private fun structuredErrors(json: JSONObject): List<Any> = buildList {
    if (!json.isNull("error")) json.opt("error")?.let(::add)
    val choices = json.optJSONArray("choices") ?: return@buildList
    for (i in 0 until choices.length()) {
        val choice = choices.optJSONObject(i) ?: continue
        if (!choice.isNull("error")) choice.opt("error")?.let(::add)
    }
}

/**
 * MOD-15: how a reply ended, read the same way for every service. A filtered or interrupted reply is half an answer
 * and must never be shown as a whole one. Null = it ended properly, or was cut at the length limit (handled apart).
 */
internal fun badEnding(finish: String?, message: JSONObject?): IOException? = when {
    finish == "content_filter" ||
        message != null && !message.isNull("refusal") && message.optString("refusal").isNotBlank() -> CompatibleRefusal()
    finish == "error" -> CompatibleHttpError(HTTP_BAD_REQUEST, embedded = true)
    finish == "insufficient_system_resource" -> CompatibleHttpError(HTTP_UNAVAILABLE, embedded = true)
    else -> null
}

private val policyHttpCodes = setOf(HTTP_FORBIDDEN, HTTP_LEGAL_RESTRICTION)

private fun choiceRefused(json: JSONObject): Boolean {
    val choices = json.optJSONArray("choices")
    return (0 until (choices?.length() ?: 0)).any { index ->
        val choice = choices?.optJSONObject(index) ?: return@any false
        choice.optString("finish_reason") == "content_filter" ||
            listOf(choice.optJSONObject("message"), choice.optJSONObject("delta")).any { part ->
                part != null && !part.isNull("refusal") && part.optString("refusal").isNotBlank()
            }
    }
}

private fun policyError(error: JSONObject): Boolean {
    val metadata = error.optJSONObject("metadata")
    return policyCode(error.opt("code")) || policyCode(error.opt("type")) ||
        policyCode(metadata?.opt("error_type")) || policyCode(metadata?.opt("code"))
}

/** Never infer a refusal from free-form remote text. Numeric codes and explicit structured metadata only. */
internal fun compatibleEnvelopeFailure(json: JSONObject, httpStatus: Int? = null): IOException? {
    val errors = structuredErrors(json)
    val objects = errors.filterIsInstance<JSONObject>()
    val embeddedCodes = objects.mapNotNull { httpCode(it.opt("code")) }
    val refused = choiceRefused(json) || httpStatus in policyHttpCodes ||
        embeddedCodes.any { it in policyHttpCodes } || objects.any(::policyError)
    if (refused) return CompatibleRefusal(httpStatus?.takeIf { it in policyHttpCodes }
        ?: embeddedCodes.firstOrNull { it in policyHttpCodes })
    return if (errors.isNotEmpty() || httpStatus != null)
        CompatibleHttpError(httpStatus ?: embeddedCodes.firstOrNull() ?: HTTP_BAD_REQUEST, httpStatus in setOf(
            HTTP_PAYMENT_REQUIRED, HTTP_RATE_LIMIT),
            definiteRejected = httpStatus in setOf(HTTP_UNAUTHORIZED, HTTP_NOT_FOUND),
            embedded = httpStatus == null) else null
}

internal fun compatibleHttpFailure(code: Int, raw: String): IOException =
    compatibleEnvelopeFailure(runCatching { JSONObject(raw) }.getOrElse { JSONObject() }, code)
        ?: CompatibleHttpError(code)
