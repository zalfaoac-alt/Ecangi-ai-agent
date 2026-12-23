package org.ecangi.agent.iaaa.composio

import android.content.Context
import java.io.File
import java.security.MessageDigest
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONObject

internal class ComposioKey(context: Context) {
    private val root = context.applicationContext.noBackupFilesDir
    private val credentials = GroqKeyStore(context.applicationContext, "composio")

    init { AccountRules.install(context) }

    fun present(): Boolean = runCatching { credentials.read().isNotBlank() }.getOrDefault(false)

    private var active: Pair<String, ComposioClient>? = null

    @Synchronized fun client(): ComposioClient {
        val key = runCatching { credentials.read() }.getOrDefault("").takeIf { it.isNotBlank() }
            ?: throw ComposioFailure(ComposioError.AUTH)
        val scopeId = scope(key)
        active?.takeIf { it.first == scopeId }?.let { return it.second }
        val file = File(root, "composio-router-v1-" + scopeId + ".json")
        val store = object : ComposioSessionStore {
            override fun read() = SecureJson.text(file)?.let { JSONObject(it).optString("session_id") }
                ?.takeIf { ComposioClient.id(it) }
            override fun write(id: String?) = SecureJson.write(file, JSONObject().put("session_id", id).toString())
        }
        return ComposioClient({ key }, store).also { active = scopeId to it }
    }

    companion object {
        internal fun afterCredentialWrite(
            registry: org.ecangi.agent.iaaa.modules.ModuleRegistry? =
                org.ecangi.agent.iaaa.modules.ModuleRegistry.activeOrNull()
        ) {
            ComposioModule.clearConnection()
            ComposioSituation.forget()
            registry?.refreshDefaultAvailability(ComposioModule.ID)
        }

        internal fun scope(key: String): String =
            MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it.toInt() and 255) }
    }
}
