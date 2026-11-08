package org.ecangi.agent

import android.content.Context

/** Simple synchronous persistence for both chat providers. Never log API key values. */
class GroqKeyStore(context: Context, private val provider: String = "groq") {
    init { require(provider == "groq" || provider == "gemini") }
    private val contextNoBackupDir = context.applicationContext.noBackupFilesDir
    private val prefs = context.applicationContext.getSharedPreferences("ignacio_basic_prefs", Context.MODE_PRIVATE)
    private val field = if (provider == "groq") "groq_key" else "gemini_key"

    @Synchronized fun read(): String {
        val current = prefs.getString(field, "") ?: ""
        if (current.isNotBlank() || provider != "groq") return current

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
            if (!prefs.edit().putString(field, recovered).commit()) return recovered
            if (prefs.getString(field, "") != recovered) return recovered
            recovered
        } catch (_: Exception) {
            // Unavailable legacy key must not break settings or keyboard voice input.
            current
        }
    }

    @Synchronized fun save(value: String) {
        require(value.length <= 512)
        val success = prefs.edit().putString(field, value).commit()
        check(success) { "API key storage commit failed" }
        check(read() == value) { "API key read-after-write verification failed" }
    }

    @Synchronized fun clear() {
        check(prefs.edit().remove(field).commit()) { "API key removal failed" }
        check(read().isEmpty()) { "API key removal verification failed" }
    }
}
