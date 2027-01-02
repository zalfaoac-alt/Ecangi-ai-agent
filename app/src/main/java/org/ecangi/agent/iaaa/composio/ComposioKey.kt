package org.ecangi.agent.iaaa.composio

import android.content.Context
import java.io.File
import java.security.MessageDigest
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.screen.StopPermit
import org.json.JSONObject

internal class ComposioKey(context: Context) {
    private val root = context.applicationContext.noBackupFilesDir
    private val credentials = GroqKeyStore(context.applicationContext, "composio")
    private val direct = DirectGmailAccount.Store(context)

    init {
        AccountRules.install(context)
        direct.read()?.let { AccountRules.visible("gmail", listOf(ComposioClient.Account(it.id, it.address))) }
    }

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
            else FailoverGmailClient({ key }, store, DirectGmail(mail, GmailImapMailbox(mail), StopPermit::take))
        return client.also { active = identity to it }
    }

    private fun accounts() = ComposioAccounts({ runCatching { credentials.read() }.getOrDefault("") })

    /** null: no Composio key yet, so there is no directory to ask. */
    fun directory(search: String, from: String? = null): AppDirectory.Found? =
        if (runCatching { credentials.read() }.getOrDefault("").isBlank()) null else accounts().directory(search, from)

    /** The accounts as Composio has them now; null when there is no Composio key, so there is nothing to ask. */
    fun linked(): List<ComposioAccounts.Row>? =
        if (runCatching { credentials.read() }.getOrDefault("").isBlank()) null else accounts().list().also { live ->
            // The provider has already validated the owner and IDs; register these accounts before showing controls.
            live.groupBy { it.toolkit }.forEach { (toolkit, rows) ->
                AccountRules.visible(toolkit, rows.map { ComposioClient.Account(it.id, it.label) })
            }
        }

    /**
     * Ends one link by his own press. What Eagle knows of the account is dropped only when it is gone.
     * [alreadyGone]: the provider no longer has it, so only the line here is removed.
     */
    fun disconnect(id: String, alreadyGone: Boolean = false): ComposioAccounts.End {
        val end = when {
            directMailbox(id) -> {
                if (direct.removeIf(id)) ComposioAccounts.End.GONE_APP_NOT_CONFIRMED
                else ComposioAccounts.End.STILL_LINKED
            }
            alreadyGone -> ComposioAccounts.End.GONE
            else -> accounts().disconnect(id)
        }
        if (end == ComposioAccounts.End.GONE || end == ComposioAccounts.End.GONE_APP_NOT_CONFIRMED) AccountRules.forget(
            id)
        // Also when it is not certain: the next message asks again instead of trusting what was known before.
        afterCredentialWrite()
        return end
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
