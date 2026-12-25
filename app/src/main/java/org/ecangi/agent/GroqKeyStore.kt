package org.ecangi.agent

import android.content.Context
import android.util.Log
import android.content.SharedPreferences
import androidx.annotation.VisibleForTesting
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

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
    private val prefs: SharedPreferences? by lazy {
        testStorage?.let { return@lazy it(provider) }
        val app = context.applicationContext
        fun createSecure(): SharedPreferences {
            val master = MasterKey.Builder(app)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
            return EncryptedSharedPreferences.create(
                app, if (provider == "dynamic_provider_registry") "ignacio_dynamic_provider_registry_v1"
                    else "ignacio_secure_keys_v1", master,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }
        try {
            createSecure()
        } catch (e: java.security.GeneralSecurityException) {
            if (provider == "dynamic_provider_registry" || preserveOnFailure) {
                // Never delete the dynamic registry or any other credential when its key is unavailable.
                Log.e("IgnacioKeyStore", "Dynamic provider registry unavailable; no reset performed")
                return@lazy null
            }
            // An unreadable encrypted preferences file can result from a restored
            // backup with no matching Android Keystore key. The old API key is lost.
            Log.e("IgnacioKeyStore", "Encrypted preferences unreadable; attempting reset", e)
            if (!app.deleteSharedPreferences("ignacio_secure_keys_v1")) {
                Log.e("IgnacioKeyStore", "Could not reset encrypted preferences")
                null
            } else {
                try {
                    createSecure()
                } catch (retry: Exception) {
                    Log.e("IgnacioKeyStore", "Secure preferences recovery failed", retry)
                    null
                }
            }
        } catch (e: Exception) {
            // Never store API keys in plaintext as a fallback.
            if (provider == "dynamic_provider_registry" || preserveOnFailure) Log.e("IgnacioKeyStore",
                "Encrypted registry unavailable")
            else Log.e("IgnacioKeyStore", "Secure key storage unavailable", e)
            null
        }
    }
    companion object {
        /** Tests only: a phone's sealed storage does not exist outside Android. Null = it cannot be opened. */
        @Volatile
        @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
        internal var testStorage: ((String) -> SharedPreferences?)? = null
    }

    private fun securePrefs(): SharedPreferences =
        prefs ?: throw IllegalStateException("Encrypted credential storage unavailable; key not saved")
    private val recordStore = provider.startsWith("free_model_") || provider == "dynamic_provider_registry"
    private val field = "${provider}_key"
    /** Both keys open the same Gmail tools, so a change of either refreshes them. */
    private val mailKey = provider in setOf("composio", "gmail_direct")

    @Synchronized fun read(): String {
        if (prefs == null) {
            if (provider == "dynamic_provider_registry" || preserveOnFailure) error(
                "Encrypted provider registry unavailable")
            return ""
        }
        val current = securePrefs().getString(field, "") ?: ""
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

    private fun saveEncrypted(value: String) {
        check(securePrefs().edit().putString(field, value).commit()) { "Secure key write failed" }
        check(securePrefs().getString(field, "") == value) { "Secure key verification failed" }
    }

    @Synchronized fun clear() {
        check(securePrefs().edit().remove(field).commit()) { "API key removal failed" }
        if (!recordStore) check(legacyPrefs.edit().remove(field).commit()) { "Legacy key removal failed" }
        check(securePrefs().getString(field, "").isNullOrEmpty()) { "API key removal verification failed" }
        if (mailKey) org.ecangi.agent.iaaa.composio.ComposioKey.afterCredentialWrite()
    }
}
