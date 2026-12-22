package org.ecangi.agent.iaaa.provider

import org.ecangi.agent.iaaa.ProviderFailure
import org.json.JSONObject
import java.io.IOException

/** Provider-owned failure metadata only. Never show the remote error body, which can echo keys or private prompts. */
class CompatibleHttpError(val code: Int) : IOException("Backup HTTP $code") {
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

internal fun compatibleHttpFailure(code: Int, raw: String): IOException {
    val error = runCatching { JSONObject(raw).optJSONObject("error") }.getOrNull()
    val category = error?.optString("code").orEmpty()
    return if (code in setOf(403, 451) ||
        category in setOf("content_filter", "content_policy_violation", "safety_violation"))
        CompatibleRefusal(code) else CompatibleHttpError(code)
}
