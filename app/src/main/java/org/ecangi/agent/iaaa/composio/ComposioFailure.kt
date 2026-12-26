package org.ecangi.agent.iaaa.composio

import java.io.IOException
import org.json.JSONObject

internal interface ComposioSessionStore {
    fun read(): String?
    fun write(id: String?)
}

internal enum class ComposioError { AUTH, NOT_FOUND, RATE_LIMIT, PROVIDER, NETWORK,
    /** His sign-in to the app ended by itself, or access was withdrawn. Nothing was sent. */
    CONNECTION_EXPIRED, CONNECTION_REVOKED }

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

        /** [ended] asks why no usable account is left; when that cannot be answered, nothing is claimed about it. */
        fun noAccount(app: String, excluded: Boolean, ended: () -> ComposioError?): ComposioFailure = if (excluded) excluded()
            else ComposioFailure(try { ended() } catch (_: ComposioFailure) { null } ?: ComposioError.NOT_FOUND,
                diagnostic = SignInEnded.APP_ACCOUNT.name, app = app)

        fun network(timedOut: Boolean): ComposioFailure =
            ComposioFailure(ComposioError.NETWORK).also { it.timedOut = timedOut }
    }
}
