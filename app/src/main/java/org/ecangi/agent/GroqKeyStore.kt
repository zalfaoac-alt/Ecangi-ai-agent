package org.ecangi.agent

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.VisibleForTesting
import org.ecangi.agent.iaaa.diag.ServiceCredentialCheck

private const val KIBIBYTE = 1024
private const val MAX_CREDENTIAL_LENGTH = 512
private const val MAX_RECORD_LENGTH = 4096

/** Simple synchronous persistence for both chat providers. Never log API key values. */
class GroqKeyStore(context: Context, private val provider: String = "groq",
                   private val preserveOnFailure: Boolean = false) {
    init { require(provider in setOf("groq", "gemini", "openrouter", "cloudflare", "deepseek", "tavily", "exa",
        "composio", "backup_model", "gmail_direct", "free_model_groq", "free_model_cloudflare",
        "free_model_openrouter", "free_model_gemini", "dynamic_provider_registry")) }
    private val contextNoBackupDir = context.applicationContext.noBackupFilesDir
    private val legacyPrefs = context.applicationContext.getSharedPreferences("ignacio_basic_prefs", Context.MODE_PRIVATE)
    private val vault by lazy {
        SealedKeyVault(AndroidKeyVault(context.applicationContext),
            if (provider == "dynamic_provider_registry") "ignacio_dynamic_provider_registry_v1"
            else "ignacio_secure_keys_v1")
    }
    private val recordStore = provider.startsWith("free_model_") || provider == "dynamic_provider_registry"

    /** Null: it does not open now. Keys are never stored in plaintext instead. */
    private fun opened(): SharedPreferences? = testStorage.let { if (it != null) it(provider) else vault.reading() }

    /** Only a key the owner enters himself may take the place of a file that is proven unreadable for good. */
    private fun openedForWriting(): SharedPreferences? = testStorage.let {
        if (it != null) it(provider) else vault.writing(mayReplace = !recordStore && !preserveOnFailure) }

    /** The sealed storage does not open now. Then a missing key is not proven missing. */
    val unavailable: Boolean get() = opened() == null

    companion object {
        /** Tests only: a phone's sealed storage does not exist outside Android. Null = it cannot be opened. */
        @Volatile
        @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
        internal var testStorage: ((String) -> SharedPreferences?)? = null
        private val CREDENTIAL_LOCK = Any()
    }

    private fun securePrefs(): SharedPreferences =
        openedForWriting() ?: throw IllegalStateException("Encrypted credential storage unavailable; key not saved")
    private val field = "${provider}_key"
    private val revisionField = "${field}_revision"
    private val validationField = "${field}_validation"
    private val tracked = provider in setOf("deepseek", "gemini", "tavily", "exa", "composio")

    /** Key material never enters an evidence record; a revision prevents late results validating a replacement. */
    internal class CredentialSnapshot(val key: String, val revision: String)
    internal fun credentialSnapshot(): CredentialSnapshot? = synchronized(CREDENTIAL_LOCK) {
        if (!tracked) return@synchronized null
        val sealed = opened() ?: return@synchronized null
        val key = sealed.getString(field, "").orEmpty()
        if (key.isBlank()) null else CredentialSnapshot(key, sealed.getString(revisionField, "").orEmpty())
    }

    internal fun validation(): ServiceCredentialCheck.Evidence? = synchronized(CREDENTIAL_LOCK) {
        if (!tracked) return@synchronized null
        val sealed = opened() ?: return@synchronized null
        if (sealed.getString(field, "").isNullOrBlank()) null
        else ServiceCredentialCheck.Evidence.decode(sealed.getString(validationField, "").orEmpty())
    }

    internal fun recordValidation(snapshot: CredentialSnapshot, proof: ServiceCredentialCheck.Evidence): Boolean =
        synchronized(CREDENTIAL_LOCK) {
            if (!tracked) return@synchronized false
            val sealed = opened() ?: return@synchronized false
            if (sealed.getString(field, "") != snapshot.key || snapshot.key.isBlank() ||
                sealed.getString(revisionField, "").orEmpty() != snapshot.revision) return@synchronized false
            val prev = ServiceCredentialCheck.Evidence.decode(sealed.getString(validationField, "").orEmpty())
            // Observe routine HTTP success sparingly; an explicit check or a changed result is always recorded.
            if (prev != null && proof.at < prev.at) return@synchronized false
            if (prev != null && prev.status == proof.status && prev.basis == proof.basis &&
                proof.basis == ServiceCredentialCheck.Basis.REQUEST_HTTP && proof.at - prev.at < 600_000L) return@synchronized true
            val data = proof.encode()
            sealed.edit().putString(validationField, data).commit() && sealed.getString(validationField, "") == data
        }
    /** Both keys open the same Gmail tools, so a change of either refreshes them. */
    private val mailKey = provider in setOf("composio", "gmail_direct")

    @Synchronized fun read(): String {
        val sealed = opened()
        if (sealed == null) {
            if (provider == "dynamic_provider_registry" || preserveOnFailure) error(
                "Encrypted provider registry unavailable")
            return ""
        }
        val current = sealed.getString(field, "") ?: ""
        return if (current.isNotBlank() || recordStore || preserveOnFailure) current else readLegacy(current)
    }

    private fun readLegacy(current: String): String {
        val old = legacyPrefs.getString(field, "") ?: ""
        if (old.isNotBlank()) {
            saveEncrypted(old)
            check(legacyPrefs.edit().remove(field).commit()) { "Plaintext cleanup failed" }
            return old
        }
        return if (provider == "groq") recoverLegacyGroq(current) else current
    }

    private fun recoverLegacyGroq(current: String): String {

        // One-time, read-only legacy recovery. Never overwrite a current key.
        val legacyFile = java.io.File(contextNoBackupDir, "groq-key.enc")
        if (!legacyFile.exists()) return current
        return try {
            decodeLegacyGroq(legacyFile)?.takeIf { it.isNotBlank() && it.length <= 512 }
                ?.also(::saveEncrypted) ?: current
        } catch (_: Exception) {
            // Unavailable legacy key must not break settings or keyboard voice input.
            current
        }
    }

    private fun decodeLegacyGroq(legacyFile: java.io.File): String? {
            val encoded = android.util.Base64.decode(legacyFile.readText(), android.util.Base64.NO_WRAP)
            require(encoded.size > 12)
            val store = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val secret = store.getKey("ignacio-groq-key-v1", null) as? javax.crypto.SecretKey
                ?: return null
            val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(javax.crypto.Cipher.DECRYPT_MODE, secret,
                javax.crypto.spec.GCMParameterSpec(128, encoded.copyOfRange(0, 12)))
            return String(cipher.doFinal(encoded.copyOfRange(12, encoded.size)), Charsets.UTF_8)
    }

    @Synchronized fun save(value: String) {
        require(value.length <= if (provider == "dynamic_provider_registry") 2 * KIBIBYTE * KIBIBYTE else if (
            recordStore) MAX_RECORD_LENGTH else MAX_CREDENTIAL_LENGTH)
        saveEncrypted(value)
        if (!recordStore) check(legacyPrefs.edit().remove(field).commit()) { "Plaintext cleanup failed" }
        if (mailKey) org.ecangi.agent.iaaa.composio.ComposioKey.afterCredentialWrite()
    }

    private fun saveEncrypted(value: String) = synchronized(CREDENTIAL_LOCK) {
        val sealed = securePrefs()
        val revision = if (tracked) java.util.UUID.randomUUID().toString() else ""
        val edit = sealed.edit().putString(field, value)
        if (tracked) edit.putString(revisionField, revision).remove(validationField)
        check(edit.commit()) {
            "Secure key write failed"
        }
        check(sealed.getString(field, "") == value && (!tracked || sealed.getString(revisionField, "") == revision &&
            !sealed.contains(validationField))) { "Secure key verification failed" }
    }

    @Synchronized fun clear() {
        synchronized(CREDENTIAL_LOCK) {
            val sealed = checkNotNull(opened()) { "Encrypted credential storage unavailable; key not removed" }
            check(sealed.edit().remove(field).remove(revisionField).remove(validationField).commit()) { "API key removal failed" }
            check(sealed.getString(field, "").isNullOrEmpty()) { "API key removal verification failed" }
        }
        if (!recordStore) check(legacyPrefs.edit().remove(field).commit()) { "Legacy key removal failed" }
        if (mailKey) org.ecangi.agent.iaaa.composio.ComposioKey.afterCredentialWrite()
    }
}
