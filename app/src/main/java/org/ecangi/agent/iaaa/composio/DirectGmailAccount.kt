package org.ecangi.agent.iaaa.composio

import android.content.Context
import org.ecangi.agent.GroqKeyStore
import org.json.JSONObject
import java.util.Locale

/** The owner's Gmail address and Google app password, kept only in the encrypted key store. */
internal class DirectGmailAccount private constructor(val address: String, val password: String) {
    /** Changes with the address or password, and reveals neither. */
    val identity: String get() = ComposioKey.scope("${canonicalAddress(address)}\n$password")
    val id: String get() = checkNotNull(idForLabel(address))

    fun toJson(): String = JSONObject().put("address", address).put("password", password).toString()

    class Store(context: Context) {
        private val keys = GroqKeyStore(context.applicationContext, "gmail_direct")
        private companion object { val LOCK = Any() }
        fun read(): DirectGmailAccount? = synchronized(LOCK) { runCatching { fromJson(keys.read()) }.getOrNull() }
        fun save(account: DirectGmailAccount) = synchronized(LOCK) { keys.save(account.toJson()); ComposioSituation.forget() }
        /** Bind the owner's selection to the current account under the same lock as credential replacement. */
        fun removeIf(id: String): Boolean = synchronized(LOCK) {
            if (read()?.id != id) return@synchronized false
            keys.clear()
            ComposioSituation.forget()
            read() == null
        }
    }

    companion object {
        const val PREFIX = "ca_direct_"
        private const val ID_CHARS = 12
        private const val MAX_ADDRESS = 200
        private val addressPattern = Regex("""[^\s@<>,;:"()]+@[^\s@<>,;:"()]+\.[^\s@<>,;:"()]+""")
        // Google shows sixteen letters in four groups; anything else is not an app password.
        private val passwordPattern = Regex("[a-z]{16}")

        private fun canonicalAddress(address: String): String =
            address.substringBeforeLast('@') + "@" + address.substringAfterLast('@').lowercase(Locale.ROOT)

        fun idForLabel(label: String): String? = label.trim().takeIf { it.length <= MAX_ADDRESS && addressPattern.matches(it) }
            ?.let { PREFIX + ComposioKey.scope(canonicalAddress(it)).take(ID_CHARS) }

        /** Only the exact old ID derived from that label can be migrated; arbitrary labels are not aliases. */
        fun legacyIdForLabel(label: String): String? = label.trim().takeIf { it.length <= MAX_ADDRESS && addressPattern.matches(it) }
            ?.let { PREFIX + ComposioKey.scope(it).take(ID_CHARS) }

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
