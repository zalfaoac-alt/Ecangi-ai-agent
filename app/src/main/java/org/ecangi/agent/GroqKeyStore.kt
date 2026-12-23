package org.ecangi.agent

import android.content.Context
import android.util.Log
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** Simple synchronous persistence for both chat providers. Never log API key values. */
class GroqKeyStore(context: Context, private val provider: String = "groq") {
    init { require(provider in setOf("groq", "gemini", "openrouter", "cloudflare", "deepseek", "tavily", "exa",
        "composio", "backup_model", "gmail_direct", "free_model_groq", "free_model_cloudflare",
        "free_model_openrouter", "free_model_gemini")) }
    private val contextNoBackupDir = context.applicationContext.noBackupFilesDir
    private val legacyPrefs = context.applicationContext.getSharedPreferences("ignacio_basic_prefs", Context.MODE_PRIVATE)
    private val prefs: SharedPreferences? by lazy {
        val app = context.applicationContext
        fun createSecure(): SharedPreferences {
            val master = MasterKey.Builder(app)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
            return EncryptedSharedPreferences.create(
                app, "ignacio_secure_keys_v1", master,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }
        try {
            createSecure()
        } catch (e: java.security.GeneralSecurityException) {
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
            Log.e("IgnacioKeyStore", "Secure key storage unavailable", e)
            null
        }
    }
    private fun securePrefs(): SharedPreferences =
        prefs ?: throw IllegalStateException("Encrypted credential storage unavailable; key not saved")
    private val field = "${provider}_key"
    /** Both keys open the same Gmail tools, so a change of either refreshes them. */
    private val mailKey = provider in setOf("composio", "gmail_direct")

    @Synchronized fun read(): String {
        if (prefs == null) return ""
        val current = securePrefs().getString(field, "") ?: ""
        if (current.isNotBlank()) return current
        if (provider.startsWith("free_model_")) return current
        val old = legacyPrefs.getString(field, "") ?: ""
        if (old.isNotBlank()) {
            saveEncrypted(old)
            check(legacyPrefs.edit().remove(field).commit()) { "Plaintext cleanup failed" }
            return old
        }
        if (provider != "groq") return current

        // One-time, read-only legacy recovery. Never overwrite a current key.
        val legacyFile = java.io.File(contextNoBackupDir, "groq-key.enc")
        if (!legacyFile.exists()) return current
        return try {
            val encoded = android.util.Base64.decode(legacyFile.readText(), android.util.Base64.NO_WRAP)
            require(encoded.size > 12)
            val store = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val secret = store.getKey("ignacio-groq-key-v1", null) as? javax.crypto.SecretKey
                ?: return current
            val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(javax.crypto.Cipher.DECRYPT_MODE, secret,
                javax.crypto.spec.GCMParameterSpec(128, encoded.copyOfRange(0, 12)))
            val recovered = String(cipher.doFinal(encoded.copyOfRange(12, encoded.size)), Charsets.UTF_8)
            if (recovered.isBlank() || recovered.length > 512) return current
            saveEncrypted(recovered)
            recovered
        } catch (_: Exception) {
            // Unavailable legacy key must not break settings or keyboard voice input.
            current
        }
    }

    @Synchronized fun save(value: String) {
        require(value.length <= if (provider.startsWith("free_model_")) 4096 else 512)
        saveEncrypted(value)
        if (!provider.startsWith("free_model_")) check(legacyPrefs.edit().remove(field).commit()) { "Plaintext cleanup failed" }
        if (mailKey) org.ecangi.agent.iaaa.composio.ComposioKey.afterCredentialWrite()
    }

    private fun saveEncrypted(value: String) {
        check(securePrefs().edit().putString(field, value).commit()) { "Secure key write failed" }
        check(securePrefs().getString(field, "") == value) { "Secure key verification failed" }
    }

    @Synchronized fun clear() {
        check(securePrefs().edit().remove(field).commit()) { "API key removal failed" }
        if (!provider.startsWith("free_model_")) check(legacyPrefs.edit().remove(field).commit()) { "Legacy key removal failed" }
        check(securePrefs().getString(field, "").isNullOrEmpty()) { "API key removal verification failed" }
        if (mailKey) org.ecangi.agent.iaaa.composio.ComposioKey.afterCredentialWrite()
    }
}
