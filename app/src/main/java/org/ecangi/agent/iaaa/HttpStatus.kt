package org.ecangi.agent.iaaa

/** HTTP response status vocabulary shared by transport and receipt validators. */
internal object HttpStatus {
    const val OK = 200
    const val ACCEPTED = 202
    const val BAD_REQUEST = 400
    const val UNAUTHORIZED = 401
    const val PAYMENT_REQUIRED = 402
    const val FORBIDDEN = 403
    const val NOT_FOUND = 404
    const val TOO_MANY_REQUESTS = 429
    const val INTERNAL_ERROR = 500
    const val UNAVAILABLE = 503
    private const val FIRST = 100
    private const val SUCCESS_LAST = 299
    private const val LAST = 599

    val success = OK..SUCCESS_LAST
    val serverErrors = INTERNAL_ERROR..LAST
    val valid = FIRST..LAST

    /** A missing HTTP status is permitted for a local receipt. Never coerce text or fractions. */
    fun optionalSuccess(value: Any?): Boolean = when (value) {
        null -> true
        is Int -> value in success
        is Long -> value in OK.toLong()..SUCCESS_LAST.toLong()
        else -> false
    }
}
