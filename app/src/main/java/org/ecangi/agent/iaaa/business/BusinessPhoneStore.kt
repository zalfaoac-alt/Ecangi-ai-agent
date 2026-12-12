package org.ecangi.agent.iaaa.business

import org.json.JSONObject

internal fun requireBusinessRecordKey(key: String) {
    require(key == "business-registry" || key.startsWith("catalog-")) { "Unknown business store lane" }
    if (key != "business-registry") requireBusinessId(key.removePrefix("catalog-"))
}

/** Transport only. No network, account verification, receipt, connector dispatch, or owner approval is inferred. */
internal interface BusinessRecordBackend {
    fun read(key: String): String?
    fun write(key: String, body: String)
}

internal class BusinessPhoneStore(private val backend: BusinessRecordBackend) {
    companion object {
        private val lock = Any()
        private const val registryKey = "business-registry"
    }

    fun profile(id: String): BusinessProfile? = synchronized(lock) {
        requireBusinessId(id); registry().profiles[id]
    }

    fun saveProfile(profile: BusinessProfile): Unit = synchronized(lock) {
        val snapshot = registry()
        writeRegistry(snapshot.copy(profiles = snapshot.profiles + (profile.id to profile)))
    }

    fun channels(businessId: String): List<BusinessChannel> = synchronized(lock) {
        requireBusinessId(businessId)
        val snapshot = registry()
        require(businessId in snapshot.profiles) { "Unknown business" }
        snapshot.channels.filter { it.businessId == businessId }
    }

    fun channel(businessId: String, phoneNumberId: String): BusinessChannel? =
        channels(businessId).firstOrNull { it.phoneNumberId == phoneNumberId }

    fun registerChannel(channel: BusinessChannel): Unit = synchronized(lock) {
        require(channel.verification == NumberVerification.UNVERIFIED) { "No provider verification receipt" }
        val snapshot = registry()
        require(channel.businessId in snapshot.profiles) { "Unknown business" }
        val exact = snapshot.channels.firstOrNull { it.phoneNumberId == channel.phoneNumberId }
        require(exact == null || (exact.businessId == channel.businessId && exact.displayNumber == channel.displayNumber &&
            exact.wabaId == channel.wabaId && exact.metaAccountId == channel.metaAccountId)) { "Existing number identity cannot be reassigned" }
        require(snapshot.channels.none { it.displayNumber == channel.displayNumber && it.phoneNumberId != channel.phoneNumberId }) {
            "International number already registered under a different identity"
        }
        writeRegistry(snapshot.copy(channels = snapshot.channels.filterNot { it.phoneNumberId == channel.phoneNumberId } + channel))
    }

    fun catalog(businessId: String): BusinessCatalog? = synchronized(lock) {
        requireKnownBusiness(businessId)
        backend.read("catalog-$businessId")?.let { BusinessRecordJson.catalogFromStorage(JSONObject(it), businessId) }
    }

    fun saveCatalog(businessId: String, catalog: BusinessCatalog): Unit = synchronized(lock) {
        requireKnownBusiness(businessId)
        val key = "catalog-$businessId"
        backend.read(key)?.let { BusinessRecordJson.catalogFromStorage(JSONObject(it), businessId) }
        val validated = BusinessRecordJson.catalogToStorage(catalog, businessId)
        BusinessRecordJson.catalogFromStorage(validated, businessId)
        backend.write(key, validated.toString())
    }

    private fun requireKnownBusiness(id: String) {
        requireBusinessId(id); require(id in registry().profiles) { "Unknown business" }
    }

    private fun registry(): BusinessRecordJson.Registry =
        backend.read(registryKey)?.let { BusinessRecordJson.registryFromStorage(JSONObject(it)) }
            ?: BusinessRecordJson.Registry(emptyMap(), emptyList())

    private fun writeRegistry(snapshot: BusinessRecordJson.Registry) {
        val validated = BusinessRecordJson.registryToStorage(snapshot)
        BusinessRecordJson.registryFromStorage(validated)
        backend.write(registryKey, validated.toString())
    }
}
