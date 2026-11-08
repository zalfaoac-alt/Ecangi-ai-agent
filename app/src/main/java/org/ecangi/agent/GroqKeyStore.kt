package org.ecangi.agent

import android.content.Context

/** Simple synchronous persistence for both chat providers. Never log API key values. */
class GroqKeyStore(context: Context, private val provider: String = "groq") {
    init { require(provider == "groq" || provider == "gemini") }
    private val prefs = context.applicationContext.getSharedPreferences("ignacio_basic_prefs", Context.MODE_PRIVATE)
    private val field = if (provider == "groq") "groq_key" else "gemini_key"

    @Synchronized fun read(): String = prefs.getString(field, "") ?: ""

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
