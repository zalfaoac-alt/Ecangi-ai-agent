package org.ecangi.agent.iaaa.business

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BusinessRecordJsonTest {
    @Test fun schemaRoundtripAndCrossTenantPayloadRefusal() {
        val a = profile("tenant-a")
        val b = profile("tenant-b")
        val registry = BusinessRecordJson.Registry(mapOf(a.id to a, b.id to b), listOf(channel(a.id)))
        assertEquals(registry, BusinessRecordJson.registryFromStorage(JSONObject(BusinessRecordJson.registryToStorage(registry).toString())))
        val catalog = fixtureCatalog("example")
        val encoded = JSONObject(BusinessRecordJson.catalogToStorage(catalog, a.id).toString())
        assertEquals(catalog, BusinessRecordJson.catalogFromStorage(encoded, a.id))
        assertThrows(IllegalArgumentException::class.java) { BusinessRecordJson.catalogFromStorage(encoded, b.id) }
        encoded.put("version", 2)
        assertThrows(IllegalArgumentException::class.java) { BusinessRecordJson.catalogFromStorage(encoded, a.id) }
    }
    @Test fun authenticatedRegistryCannotContainAnUnknownOwnerOrDuplicateNumber() {
        val a = profile("tenant-a")
        assertThrows(IllegalArgumentException::class.java) {
            BusinessRecordJson.Registry(mapOf(a.id to a), listOf(channel("tenant-b")))
        }
        assertThrows(IllegalArgumentException::class.java) {
            BusinessRecordJson.Registry(mapOf(a.id to a), listOf(channel(a.id), channel(a.id, phoneId = "24")))
        }
    }
}
