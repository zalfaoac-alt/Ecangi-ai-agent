package org.ecangi.agent

import android.content.Context
import android.util.Log
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** Simple synchronous persistence for both chat providers. Never log API key values. */
class GroqKeyStore(context: Context, private val provider: String = "groq") {
    init { require(provider == "groq" || provider == "gemini") }
    private val contextNoBackupDir = context.applicationContext.noBackupFilesDir
    private val legacyPrefs = context.applicationContext.getSharedPreferences("ignacio_basic_prefs", Context.MODE_PRIVATE)
    private val prefs: SharedPreferences? by lazy {
        try {
            val app = context.applicationContext
            val master = MasterKey.Builder(app).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
            EncryptedSharedPreferences.create(app, "ignacio_secure_keys_v1", master,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
        } catch (e: Exception) {
            // Fail closed: never downgrade API credentials to plaintext.
            Log.e("IgnacioKeyStore", "Secure key storage unavailable; reconfiguration required", e)
            null
        }
    }
    private fun securePrefs(): SharedPreferences =
        prefs ?: throw IllegalStateException("Encrypted credential storage unavailable; key not saved")
    private val field = if (provider == "groq") "groq_key" else "gemini_key"

    @Synchronized fun read(): String {
        if (prefs == null) return ""
        if (provider == "groq" && BuildConfig.GROQ_API_KEY.isNotBlank()) {
            val embedded = BuildConfig.GROQ_API_KEY
            if (securePrefs().getString(field, "") != embedded) saveEncrypted(embedded)
            return embedded
        }
        val current = securePrefs().getString(field, "") ?: ""
        if (current.isNotBlank()) return current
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
        require(value.length <= 512)
        saveEncrypted(value)
        check(legacyPrefs.edit().remove(field).commit()) { "Plaintext cleanup failed" }
    }

    private fun saveEncrypted(value: String) {
        check(securePrefs().edit().putString(field, value).commit()) { "Secure key write failed" }
        check(securePrefs().getString(field, "") == value) { "Secure key verification failed" }
    }

    @Synchronized fun clear() {
        check(securePrefs().edit().remove(field).commit()) { "API key removal failed" }
        check(legacyPrefs.edit().remove(field).commit()) { "Legacy key removal failed" }
        check(securePrefs().getString(field, "").isNullOrEmpty()) { "API key removal verification failed" }
    }
}
