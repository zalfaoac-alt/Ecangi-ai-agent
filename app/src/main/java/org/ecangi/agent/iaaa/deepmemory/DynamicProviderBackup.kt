package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.provider.list

import android.content.Context
import org.ecangi.agent.iaaa.provider.BackupModel
import org.ecangi.agent.iaaa.provider.DynamicProviderRegistry
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.provider.FreeProviderProfile
import org.ecangi.agent.iaaa.provider.FreeProviderSlot
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** Only endpoint/model metadata transfers; this is not a credential or authorization transfer. */
internal object DynamicProviderBackup {
    const val STORE = "dynamic_provider_registry"
    const val FIELD = "dynamic_providers"
    private fun safe(profile: DynamicProviderRegistry.Profile): Boolean =
        listOf(profile.model.name, profile.model.baseUrl, profile.model.model).all { BackupSecretValues.text(it) == it }

    /** Retain configuration from the old singleton backup and known free slots as disabled registry
     * entries, without transferring their credentials, live state, exam proof or authorizations. */
    fun legacy(context: Context): JSONArray = JSONArray().apply {
        val backup = BackupModel.Store(context)
        backup.read()?.let {
            legacyRow("backup_model", it, GroqKeyStore(context, "backup_model", preserveOnFailure = true).read())
        }?.let(::put)
        FreeProviderSlot.entries.forEach { slot ->
            val record = GroqKeyStore(context, slot.storage, preserveOnFailure = true).read()
            if (record.isNotBlank()) {
                val profile = requireNotNull(FreeProviderProfile.decode(slot, record)) {
                    "Unreadable legacy provider configuration" }
                legacyRow(slot.storage, profile.model, profile.credential)?.let(::put)
            }
        }
    }

    internal fun legacyRow(slot: String, model: BackupModel, credential: String): JSONObject? {
        if (credential.isNotBlank() && model.toJson().contains(credential)) return null
        val id = UUID.nameUUIDFromBytes("Eagle legacy provider: $slot".toByteArray(Charsets.UTF_8)).toString()
        val profile = DynamicProviderRegistry.parseSettings(JSONArray().put(JSONObject()
            .put("id", id).put("model", model.toJson()))).single()
        return profile.takeIf(::safe)?.encode(false)
    }

    fun export(registry: DynamicProviderRegistry?, legacyRows: JSONArray = JSONArray()): JSONArray {
        val profiles = registry?.exportSettings() ?: JSONArray()
        val current = DynamicProviderRegistry.parseSettings(profiles)
        val ids = current.map { it.id }.toSet()
        val legacy = DynamicProviderRegistry.parseSettings(legacyRows).filterNot { it.id in ids }
        return JSONArray().apply { (current + legacy).filter(::safe).forEach { put(it.encode(false)) } }
    }

    /** Validate before any restore write and strip even forged executable flags/credentials. */
    fun parse(root: JSONObject): JSONArray {
        val rows = if (root.has(FIELD)) root.getJSONArray(FIELD) else return JSONArray()
        return JSONArray().apply {
            DynamicProviderRegistry.parseSettings(rows).forEach {
                require(safe(it)) { "Provider configuration contains protected data" }
                put(it.encode(false))
            }
        }
    }

    private fun digest(profile: DynamicProviderRegistry.Profile): String =
        MessageDigest.getInstance("SHA-256").digest(profile.encode().apply { remove("health") }.toString().toByteArray(
            Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    fun baseline(registry: DynamicProviderRegistry?): JSONObject = JSONObject().apply {
        registry?.list()?.forEach { put(it.id, digest(it)) }
    }

    private fun inertMatch(current: DynamicProviderRegistry.Profile, incoming: DynamicProviderRegistry.Profile) =
        current.model == incoming.model && current.credential.isEmpty() && !current.enabled && !current.paid && !current
            .eligible

    /** [unreadable]: this phone's provider storage cannot be opened, so nothing in it was restored or changed. */
    data class Result(val restored: Int = 0, val kept: Int = 0, val missing: Int = 0, val unreadable: Boolean = false)

    fun verify(registry: DynamicProviderRegistry?, rows: JSONArray, baseline: JSONObject?): Result {
        val incoming = DynamicProviderRegistry.parseSettings(rows)
        if (incoming.isEmpty()) return Result()
        val here = registry?.list()?.associateBy { it.id }.orEmpty()
        var restored = 0; var kept = 0; var missing = 0
        incoming.forEach {
            val local = here[it.id]
            if (local == null) missing++
            else if (baseline?.has(it.id) == true) {
                if (digest(local) == baseline.getString(it.id)) kept++ else missing++
            } else if (inertMatch(local, it)) restored++
            else missing++
        }
        val incomingIds = incoming.map { it.id }.toSet()
        baseline?.keys()?.forEach { id ->
            if (id !in incomingIds && here[id]?.let(::digest) != baseline.getString(id)) missing++
        }
        return Result(restored, kept, missing)
    }

    fun restore(registry: DynamicProviderRegistry?, rows: JSONArray): Int {
        if (rows.length() == 0 || DynamicProviderRestore.unreadable(registry)) return 0
        val store = requireNotNull(registry) { "Provider settings storage unavailable" }
        val before = baseline(store)
        store.restoreSettings(rows)
        val result = verify(store, rows, before)
        check(result.missing == 0) { "Provider settings restore verification failed" }
        return result.restored
    }
}
