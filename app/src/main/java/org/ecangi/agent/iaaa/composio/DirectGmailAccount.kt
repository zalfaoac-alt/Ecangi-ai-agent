package org.ecangi.agent.iaaa.composio

import android.content.Context
import org.ecangi.agent.GroqKeyStore
import org.json.JSONObject

/** The owner's Gmail address and Google app password, kept only in the encrypted key store. */
internal class DirectGmailAccount private constructor(val address: String, val password: String) {
    /** Changes with the address or password, and reveals neither. */
    val identity: String get() = ComposioKey.scope("$address\n$password")
    val id: String get() = PREFIX + ComposioKey.scope(address).take(ID_CHARS)

    fun toJson(): String = JSONObject().put("address", address).put("password", password).toString()

    class Store(context: Context) {
        private val keys = GroqKeyStore(context.applicationContext, "gmail_direct")
        fun read(): DirectGmailAccount? = runCatching { fromJson(keys.read()) }.getOrNull()
        fun save(account: DirectGmailAccount) { keys.save(account.toJson()); ComposioSituation.forget() }
        /** From the next message on Eagle no longer counts this mailbox as linked. */
        fun remove() { keys.clear(); ComposioSituation.forget() }
    }

    companion object {
        const val PREFIX = "ca_direct_"
        private const val ID_CHARS = 12
        private const val MAX_ADDRESS = 200
        private val addressPattern = Regex("""[^\s@<>,;:"()]+@[^\s@<>,;:"()]+\.[^\s@<>,;:"()]+""")
        // Google shows sixteen letters in four groups; anything else is not an app password.
        private val passwordPattern = Regex("[a-z]{16}")

        /** Pure: the account as typed, or null. An ordinary Google password is refused by its shape. */
        fun of(address: String, password: String): DirectGmailAccount? {
            val mail = address.trim()
            val secret = password.filterNot { it.isWhitespace() || it == '\u00a0' }
            val valid = mail.length <= MAX_ADDRESS && addressPattern.matches(mail) && passwordPattern.matches(secret)
            return if (valid) DirectGmailAccount(mail, secret) else null
        }

        fun fromJson(text: String): DirectGmailAccount? = text.takeIf { it.isNotBlank() }
            ?.let(::JSONObject)?.let { of(it.optString("address"), it.optString("password")) }
    }
}
