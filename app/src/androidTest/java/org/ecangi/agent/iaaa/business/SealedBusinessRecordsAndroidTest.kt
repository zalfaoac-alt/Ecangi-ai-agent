package org.ecangi.agent.iaaa.business

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SealedBusinessRecordsAndroidTest {
    @Test fun encryptsInPrivateNoBackupStorageAndRefusesDamagedOrPlainBytes() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val key = "catalog-fixture-" + UUID.randomUUID()
        val stem = File(File(context.noBackupFilesDir, "business-v1"), "$key.json")
        val fixture = "{\"name\":\"synthetic business\"}"
        try {
            val store = SealedBusinessRecords(context)
            assertNull(store.read(key))
            store.write(key, fixture)
            assertEquals(fixture, SealedBusinessRecords(context).read(key))
            val sealed = stem.readBytes()
            assertTrue(MemoryCrypto.isSealed(sealed))
            assertFalse(sealed.toString(Charsets.UTF_8).contains("synthetic business"))

            val corrupt = sealed.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
            stem.writeBytes(corrupt)
            assertThrows(SecureJson.Damaged::class.java) { store.read(key) }
            stem.writeText(fixture)
            assertThrows(IllegalArgumentException::class.java) { store.read(key) }
            assertThrows(IllegalArgumentException::class.java) { store.write(key, "{}") }
            assertEquals(fixture, stem.readText())
        } finally {
            listOf(stem, File(stem.path + ".bak"), File(stem.path + ".new")).forEach { it.delete() }
        }
    }
}
