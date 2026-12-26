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
                               val httpStatus: Int? = null, val diagnostic: String? = null,
                               /** The app whose account is missing, known before any review exists. */
                               val app: String? = null) :
    IOException("Composio: " + code.name) {
    /** True when the network call ended because it timed out, not because the owner cancelled it. */
    var timedOut: Boolean = false
        private set

    /** He excluded the account: no failure of a service, and no reason to reach it another way. */
    val byHisChoice: Boolean get() = diagnostic == HIS_CHOICE

    companion object {
        private const val HIS_CHOICE = "ACCOUNT_EXCLUDED_BY_OWNER"

        /** Certain: nothing was sent. */
        fun excluded(code: ComposioError = ComposioError.NOT_FOUND) =
            ComposioFailure(code, outcome = "blocked", diagnostic = HIS_CHOICE)

        fun noAccount(app: String, excluded: Boolean) = if (excluded) excluded() else
            ComposioFailure(ComposioError.NOT_FOUND, diagnostic = SignInEnded.APP_ACCOUNT.name, app = app)

        fun network(timedOut: Boolean): ComposioFailure =
            ComposioFailure(ComposioError.NETWORK).also { it.timedOut = timedOut }
    }
}
