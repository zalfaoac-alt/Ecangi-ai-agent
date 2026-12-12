package org.ecangi.agent.iaaa.business

import org.junit.Assert.*
import org.junit.Test

class BusinessPhoneStoreTest {
    private class TestBackend : BusinessRecordBackend {
        val records = mutableMapOf<String, String>()
        override fun read(key: String) = records[key]
        override fun write(key: String, body: String) { records[key] = body }
    }

    @Test fun displayNumberAndProviderNumberIdAreExclusiveButMetaAccountCanBeShared() {
        val backend = TestBackend()
        val store = BusinessPhoneStore(backend)
        store.saveProfile(profile("tenant-a")); store.saveProfile(profile("tenant-b"))
        store.registerChannel(channel("tenant-a"))
        assertThrows(IllegalArgumentException::class.java) { store.registerChannel(channel("tenant-b")) }
        assertThrows(IllegalArgumentException::class.java) { store.registerChannel(channel("tenant-b", phoneId = "12")) }
        assertThrows(IllegalArgumentException::class.java) {
            store.registerChannel(channel("tenant-a").copy(wabaId = "34"))
        }
        val second = channel("tenant-b", "12", "+12025550101")
        assertThrows(IllegalArgumentException::class.java) {
            store.registerChannel(second.copy(verification = NumberVerification.VERIFIED))
        }
        store.registerChannel(second)
        assertEquals(second, BusinessPhoneStore(backend).channel("tenant-b", "12"))
        assertNull(store.channel("tenant-b", "11"))
        assertEquals(1, store.channels("tenant-a").size)
    }

    @Test fun catalogsAreBusinessScopedAndSwappedPayloadCannotBeReadOrReplaced() {
        val backend = TestBackend()
        val store = BusinessPhoneStore(backend)
        val a = "tenant-a"; val b = "tenant-b"
        store.saveProfile(profile(a)); store.saveProfile(profile(b))
        store.saveCatalog(a, fixtureCatalog("synthetic A")); store.saveCatalog(b, fixtureCatalog("synthetic B"))
        assertEquals("synthetic B", BusinessPhoneStore(backend).catalog(b)?.entries?.first()?.name)
        backend.records["catalog-$b"] = backend.records.getValue("catalog-$a")
        val snapshot = backend.records.toMap()
        assertThrows(IllegalArgumentException::class.java) { store.catalog(b) }
        assertThrows(IllegalArgumentException::class.java) { store.saveCatalog(b, fixtureCatalog("overwrite")) }
        assertEquals(snapshot, backend.records)
        assertThrows(IllegalArgumentException::class.java) { store.catalog("unknown") }
    }

    @Test fun corruptRegistryDoesNotOpenAFreshStore() {
        val backend = TestBackend()
        val store = BusinessPhoneStore(backend)
        backend.records["business-registry"] = "not json"
        assertThrows(org.json.JSONException::class.java) { store.saveProfile(profile("a")) }
        assertEquals("not json", backend.records["business-registry"])
    }
}
