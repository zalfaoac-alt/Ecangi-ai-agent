package org.ecangi.agent.iaaa.composio

import org.json.JSONObject

/**
 * What a link to one of the owner's apps is worth right now, read from the provider's own status field. An ended link
 * is not the same as an app he never linked: he has to hear that it ended, and why nothing was read or done.
 */
internal object ComposioLinkState {
    const val EXPIRED = "expired"
    const val REVOKED = "revoked"
    private const val NOT_CONNECTED = "not_connected"
    private val PENDING = setOf("INITIATED", "INITIALIZING")

    /** A state in which a new link can be prepared for him. */
    val LINKABLE = setOf(NOT_CONNECTED, EXPIRED, REVOKED)

    /** [row]: one app of the session catalog, with the account linked to it, if any. */
    fun of(row: JSONObject): String {
        val account = row.optJSONObject("connected_account")
        return when {
            row.opt("enabled") != true -> "unavailable"
            row.opt("is_no_auth") == true -> "not_required"
            account == null -> if (row.has("connected_account") && row.isNull("connected_account")) NOT_CONNECTED
                else "unknown"
            else -> ofAccount(account)
        }
    }

    fun ofAccount(account: JSONObject): String = when (account.opt("status")) {
        "EXPIRED" -> EXPIRED
        "REVOKED" -> REVOKED
        "FAILED", "INACTIVE" -> NOT_CONNECTED
        in PENDING -> enabledState(account, "pending")
        "ACTIVE" -> enabledState(account, "connected")
        else -> if (account.opt("is_disabled") == true) NOT_CONNECTED else "unknown"
    }

    private fun enabledState(account: JSONObject, active: String): String = when {
        !account.has("is_disabled") || account.opt("is_disabled") == false -> active
        account.opt("is_disabled") == true -> NOT_CONNECTED
        else -> "unknown"
    }

    /** The ended state among the owner's accounts of [toolkit]; null = none of them ended. */
    fun ended(listing: JSONObject, toolkit: String): ComposioError? {
        val rows = listing.optJSONArray("items") ?: return null
        val states = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
            .filter { it.opt("user_id") == "owner" && it.optJSONObject("toolkit")?.opt("slug") == toolkit }
            .map(::ofAccount)
        return when {
            EXPIRED in states -> ComposioError.CONNECTION_EXPIRED
            REVOKED in states -> ComposioError.CONNECTION_REVOKED
            else -> null
        }
    }

    /** For the model: what to do with a refusal about the link itself; null = not about the link. */
    fun hint(code: ComposioError): String? = when (code) {
        ComposioError.CONNECTION_EXPIRED -> "The owner's sign-in to this app expired. Nothing was read or done. " +
            "Say so, then call composio_connect for this toolkit so that he can renew it."
        ComposioError.CONNECTION_REVOKED -> "Access to this app was withdrawn. Nothing was read or done. " +
            "Say so, and call composio_connect only if he wants to link it again."
        else -> null
    }
}
