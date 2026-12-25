package org.ecangi.agent.iaaa.provider

import android.content.Context
import org.ecangi.agent.GroqKeyStore
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private const val MAX_KEY_LENGTH = 512

/**
 * One encrypted atomic registry. Names are presentation only; supported transport and billing
 * evidence, exact endpoint, key, model and revision determine eligibility. No provider names
 * are required for the OpenAI-compatible protocol.
 */
internal class DynamicProviderRegistry(private val records: Records) {
    interface Records {
        fun read(): String
        fun write(value: String)
    }

    enum class Billing { FREE, PAID, MIXED, UNKNOWN }

    internal data class State(val enabled: Boolean, val paid: Boolean,
                              val health: DynamicProviderHealth = DynamicProviderHealth(), val catalogProof: String =
                                  "")

    class Profile internal constructor(
        val id: String, val revision: String, val model: BackupModel, internal val credential: String,
        private val state: State
    ) {
        val enabled get() = state.enabled
        val paid get() = state.paid
        val health get() = state.health
        private val catalogProof get() = state.catalogProof
        // Arbitrary provider labels are supported; only the exact documented zero-price
        // request protocol earns FREE. A tariff typed by the owner cannot serve as evidence.
        val catalogFree get() = TrustedFreeContract.supports(model) && catalogProof == model.fingerprint(credential)
        val canVerifyFree get() = enabled && credential.isNotBlank() && TrustedFreeContract.supports(model) &&
            !catalogFree
        val billing get() = when {
            verifiedFree(model) || catalogFree -> Billing.FREE
            model.isOpenRouter && (model.prices.input > 0 || model.prices.output > 0) -> Billing.MIXED
            model.prices.input > 0 || model.prices.output > 0 -> Billing.PAID
            else -> Billing.UNKNOWN
        }
        val canExamine get() = enabled && credential.isNotBlank() &&
            (billing == Billing.FREE || (paid && billing in setOf(Billing.PAID, Billing.MIXED)))
        val eligible get() = canExamine && model.accepted(credential) && model.shareAll

        internal fun encode(includeKey: Boolean = true): JSONObject = JSONObject()
            .put("id", id).put("revision", revision)
            .put("model", model.copy(first = false, shareAll = includeKey && model.shareAll,
                passed = if (includeKey) model.passed else "", sees = includeKey && model.sees).toJson())
            .put("enabled", includeKey && enabled).put("paid", includeKey && paid)
            .apply { if (includeKey) { put("key", credential); put("health", health.encode()); put("free_catalog_proof",
                catalogProof) } }

        internal fun renewed(model: BackupModel = this.model, key: String = credential,
                              enabled: Boolean = this.enabled, paid: Boolean = this.paid) =
            Profile(id, UUID.randomUUID().toString(), model, key, State(enabled, paid))
    }

    constructor(context: Context) : this(object : Records {
        private val store = GroqKeyStore(context, "dynamic_provider_registry")
        override fun read() = store.read()
        override fun write(value: String) = store.save(value)
    })

    private val storage = RegistryStorage(records)
    internal fun <T> readView(block: (List<Profile>) -> T): T = synchronized(lock) { block(storage.readAll()) }
    fun add(model: BackupModel, credential: String, paid: Boolean): Profile = synchronized(lock) {
        require(validKey(credential) && !model.toJson().contains(credential))
        val profile = Profile(UUID.randomUUID().toString(), UUID.randomUUID().toString(),
            clean(model), credential, State(true, paid))
        storage.writeAll(storage.readAll() + profile)
        profile
    }

    /** Blank key reuses the previous key only at the identical endpoint. Every edit revokes old grants. */
    fun edit(id: String, model: BackupModel, credential: String, paid: Boolean): Profile? = synchronized(lock) {
        val old = get(id) ?: return@synchronized null
        val key = credential.ifBlank { old.credential.takeIf { old.model.baseUrl == model.baseUrl }.orEmpty() }
        if (!validKey(key) || model.toJson().contains(key)) return@synchronized null
        val updated = old.renewed(clean(model), key, paid = paid)
        storage.replace(updated)
        updated
    }

    fun verifyCatalog(expected: Profile, evidence: TrustedFreeContract.Evidence): Profile? = synchronized(lock) {
        if (!current(expected) || !expected.canVerifyFree || evidence.fingerprint != expected.model.fingerprint(expected
            .credential))
            return@synchronized null
        val updated = Profile(expected.id, UUID.randomUUID().toString(), expected.model, expected.credential,
            State(expected.enabled, false, expected.health, evidence.fingerprint))
        storage.replace(updated)
        updated
    }

    fun qualify(expected: Profile, result: ModelExam.Result, share: Boolean): Profile? = synchronized(lock) {
        if (result != ModelExam.Result.PASSED || !current(expected) || !expected.canExamine) return@synchronized null
        val updated = Profile(expected.id, UUID.randomUUID().toString(),
            expected.model.examined(result, expected.credential, false).copy(shareAll = share), expected.credential,
            State(expected.enabled, expected.paid, expected.health,
                if (expected.catalogFree) expected.model.fingerprint(expected.credential) else ""))
        storage.replace(updated)
        updated
    }

    fun setEnabled(id: String, enabled: Boolean): Profile? = synchronized(lock) {
        val old = get(id) ?: return@synchronized null
        if (old.enabled == enabled) return@synchronized old
        val updated = old.renewed(clean(old.model), enabled = enabled, paid = false)
        storage.replace(updated)
        updated
    }

    fun observe(profile: Profile, change: (DynamicProviderHealth) -> DynamicProviderHealth) = synchronized(lock) {
        val current = get(profile.id)?.takeIf { it.revision == profile.revision } ?: return@synchronized
        storage.replace(Profile(current.id, current.revision, current.model, current.credential, State(current.enabled,
            current.paid, change(current.health), if (current.catalogFree) current.model.fingerprint(current
                .credential) else "")))
    }

    fun remove(id: String) = synchronized(lock) { storage.writeAll(storage.readAll().filterNot { it.id == id }) }

    /** Configuration is recoverable but never a transferable network credential or grant. */
    fun exportSettings(): JSONArray = synchronized(lock) {
        JSONArray().apply { storage.readAll().filter { it.credential.isEmpty() || !it.model.toJson().contains(it
            .credential) }
            .forEach { put(it.encode(includeKey = false)) } }
    }

    fun restoreSettings(settings: JSONArray) = synchronized(lock) {
        val incoming = parseSettings(settings)
        val existing = storage.readAll()
        val ids = existing.map { it.id }.toSet()
        storage.writeAll(existing + incoming.filterNot { it.id in ids })
    }

    private class RegistryStorage(private val records: Records) {
        fun replace(profile: Profile) = writeAll(readAll().map { if (it.id == profile.id) profile else it })
        fun readAll(): List<Profile> = records.read().takeIf { it.isNotBlank() }?.let {
            decode(JSONArray(it), true)
        }.orEmpty()
        fun writeAll(profiles: List<Profile>) = records.write(JSONArray().apply {
            profiles.forEach { put(it.encode()) }
        }.toString())
    }

    companion object {
        private val lock = Any()
        private fun validKey(key: String) = key.length in 1..MAX_KEY_LENGTH && key.all { it in '!'..'~' }

        /** OpenRouter wire contract, not user-controlled display name, authorizes zero-price requests. */
        internal fun verifiedFree(model: BackupModel): Boolean =
            model.baseUrl == "https://openrouter.ai/api/v1" && model.model.endsWith(":free") &&
                '/' in model.model && model.prices == BackupModel.Prices(0.0, 0.0) && !model.first

        private fun clean(model: BackupModel): BackupModel {
            require(BackupModel.address(model.baseUrl) == model.baseUrl)
            require(model.name.isNotBlank() && model.name.none(Char::isISOControl))
            require(BackupModel.fromJson(model.toJson()) == model)
            return model.copy(first = false, shareAll = false, passed = "", sees = false)
        }

        internal fun parseSettings(settings: JSONArray): List<Profile> = decode(settings, false)
        private fun decode(array: JSONArray, includeKey: Boolean): List<Profile> {
            val ids = HashSet<String>()
            return (0 until array.length()).map { i ->
                val row = array.getJSONObject(i)
                val id = row.getString("id")
                require(UUID.fromString(id).toString() == id && ids.add(id))
                val model = requireNotNull(BackupModel.fromJson(row.getString("model")))
                val key = if (includeKey) row.optString("key") else ""
                require(key.isEmpty() || validKey(key))
                val revision = if (includeKey) row.getString("revision") else UUID.randomUUID().toString()
                require(UUID.fromString(revision).toString() == revision)
                Profile(id, revision, if (includeKey) model else clean(model), key,
                    State(includeKey && row.optBoolean("enabled"), includeKey && row.optBoolean("paid"),
                        if (includeKey) DynamicProviderHealth.decode(row.optJSONObject("health"))
                            else DynamicProviderHealth(),
                        if (includeKey) row.optString("free_catalog_proof") else ""))
            }
        }
    }
}

internal fun DynamicProviderRegistry.list(): List<DynamicProviderRegistry.Profile> = readView { it }

/** Settings may remain usable when credential storage is unavailable; runtime reads remain fail-closed. */
internal fun DynamicProviderRegistry.hasEligibleForSettings(): Boolean =
    runCatching { list().any { it.eligible } }.getOrDefault(false)

internal fun DynamicProviderRegistry.get(id: String): DynamicProviderRegistry.Profile? =
    readView { profiles -> profiles.firstOrNull { it.id == id } }

internal fun DynamicProviderRegistry.current(profile: DynamicProviderRegistry.Profile): Boolean =
    readView { profiles -> profiles.firstOrNull { it.id == profile.id }?.revision == profile.revision }
