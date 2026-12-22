package org.ecangi.agent.iaaa.composio

import android.content.Context
import java.io.File
import java.security.MessageDigest
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONObject

internal class ComposioKey(context: Context) {
    private val root = context.applicationContext.noBackupFilesDir
    private val credentials = GroqKeyStore(context.applicationContext, "composio")
    private val direct = DirectGmailAccount.Store(context)

    /** A direct Gmail login alone is enough for mail to work, with no Composio account at all. */
    fun present(): Boolean = direct.read() != null ||
        runCatching { credentials.read().isNotBlank() }.getOrDefault(false)

    private var active: Pair<String, ComposioClient>? = null

    @Synchronized fun client(): ComposioClient {
        val key = runCatching { credentials.read() }.getOrDefault("")
        val mail = direct.read()
        if (key.isBlank() && mail == null) throw ComposioFailure(ComposioError.AUTH)
        val scopeId = scope(key)
        val identity = scopeId + mail?.identity.orEmpty()
        active?.takeIf { it.first == identity }?.let { return it.second }
        val file = File(root, "composio-router-v1-" + scopeId + ".json")
        val store = object : ComposioSessionStore {
            override fun read() = SecureJson.text(file)?.let { JSONObject(it).optString("session_id") }
                ?.takeIf { ComposioClient.id(it) }
            override fun write(id: String?) = SecureJson.write(file, JSONObject().put("session_id", id).toString())
        }
        val client = if (mail == null) ComposioClient({ key }, store)
            else FailoverGmailClient({ key }, store, DirectGmail(mail, GmailImapMailbox(mail)) { start ->
                synchronized(ScreenPolicy) { !ScreenPolicy.stopped.get() && start() }
            })
        return client.also { active = identity to it }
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
