package org.ecangi.agent.iaaa.provider

import org.ecangi.agent.iaaa.ProviderFailure
import org.json.JSONObject
import java.io.IOException

/** Provider-owned failure metadata only. Never show the remote error body, which can echo keys or private prompts. */
class CompatibleHttpError(val code: Int, val definiteQuotaRejection: Boolean = false,
                          val dailyQuotaExhausted: Boolean = false,
                          val definiteRejected: Boolean = false) : IOException("Backup HTTP $code") {
    enum class Kind { AUTHENTICATION, BALANCE, MODEL_NOT_FOUND, RATE_LIMIT, REQUEST, SERVER, REDIRECT, OTHER }
    val kind: Kind get() = when (code) {
        401 -> Kind.AUTHENTICATION
        402 -> Kind.BALANCE
        404 -> Kind.MODEL_NOT_FOUND
        429 -> Kind.RATE_LIMIT
        400, 422 -> Kind.REQUEST
        in 500..599 -> Kind.SERVER
        in 300..399 -> Kind.REDIRECT
        else -> Kind.OTHER
    }
}

/** Terminal: never retry or switch providers to get around a refusal. 403 can mean authorization OR policy. */
class CompatibleRefusal(val code: Int? = null) :
    ProviderFailure.Unavailable(code?.let { "Backup HTTP $it" } ?: "Backup provider refused this response")

private val refusalCategories = setOf("content_filter", "content_policy_violation", "safety_violation")
private fun policyCode(value: Any?): Boolean = value?.toString()?.lowercase(java.util.Locale.ROOT) in refusalCategories
private fun httpCode(value: Any?): Int? = value?.toString()?.toIntOrNull()?.takeIf { it in 400..599 }

private fun structuredErrors(json: JSONObject): List<Any> = buildList {
    if (!json.isNull("error")) json.opt("error")?.let(::add)
    val choices = json.optJSONArray("choices") ?: return@buildList
    for (i in 0 until choices.length()) {
        val choice = choices.optJSONObject(i) ?: continue
        if (!choice.isNull("error")) choice.opt("error")?.let(::add)
    }
}

/** Never infer a refusal from free-form remote text. Numeric codes and explicit structured metadata only. */
internal fun compatibleEnvelopeFailure(json: JSONObject, httpStatus: Int? = null): IOException? {
    val errors = structuredErrors(json)
    val objects = errors.filterIsInstance<JSONObject>()
    val embeddedCodes = objects.mapNotNull { httpCode(it.opt("code")) }
    val choices = json.optJSONArray("choices")
    val refusedChoice = (0 until (choices?.length() ?: 0)).any { index ->
        val choice = choices?.optJSONObject(index) ?: return@any false
        choice.optString("finish_reason") == "content_filter" ||
            listOf(choice.optJSONObject("message"), choice.optJSONObject("delta")).any { part ->
                part != null && !part.isNull("refusal") && part.optString("refusal").isNotBlank()
            }
    }
    val refused = refusedChoice || httpStatus in setOf(403, 451) || embeddedCodes.any { it in setOf(403, 451) } ||
        objects.any { error ->
            val metadata = error.optJSONObject("metadata")
            policyCode(error.opt("code")) || policyCode(error.opt("type")) ||
                policyCode(metadata?.opt("error_type")) || policyCode(metadata?.opt("code"))
        }
    if (refused) return CompatibleRefusal(httpStatus?.takeIf { it in setOf(403, 451) }
        ?: embeddedCodes.firstOrNull { it in setOf(403, 451) })
    return if (errors.isNotEmpty() || httpStatus != null)
        CompatibleHttpError(httpStatus ?: embeddedCodes.firstOrNull() ?: 400, httpStatus in setOf(402, 429),
            definiteRejected = httpStatus in setOf(401, 404)) else null
}

internal fun compatibleHttpFailure(code: Int, raw: String): IOException =
    compatibleEnvelopeFailure(runCatching { JSONObject(raw) }.getOrElse { JSONObject() }, code)
        ?: CompatibleHttpError(code)
