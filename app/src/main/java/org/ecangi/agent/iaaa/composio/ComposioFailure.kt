package org.ecangi.agent.iaaa.composio

import java.io.IOException
import org.json.JSONObject

internal interface ComposioSessionStore {
    fun read(): String?
    fun write(id: String?)
}

internal enum class ComposioError { AUTH, NOT_FOUND, RATE_LIMIT, PROVIDER, NETWORK }

internal class ComposioFailure(val code: ComposioError, val retryAfterSeconds: Long? = null,
                               val charge: JSONObject? = null, val outcome: String? = null,
                               val httpStatus: Int? = null, val diagnostic: String? = null) :
    IOException("Composio: " + code.name) {
    /** True when the network call ended because it timed out, not because the owner cancelled it. */
    var timedOut: Boolean = false
        private set

    companion object {
        fun network(timedOut: Boolean): ComposioFailure =
            ComposioFailure(ComposioError.NETWORK).also { it.timedOut = timedOut }
    }
}
