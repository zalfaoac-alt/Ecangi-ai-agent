package org.ecangi.agent

import android.content.Context

class GroqKeyStore(private val context: Context) {
    fun read(): String = ""
    fun save(value: String) { require(value.isNotBlank()) }
    fun clear() {}
}
