package org.ecangi.agent.iaaa.archive

import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import javax.crypto.spec.SecretKeySpec

class ArchiveKeyTest {
    private lateinit var dir: File
    private lateinit var db: File
    private val phone = SecretKeySpec(ByteArray(32) { 7 }, "AES")

    @Before fun setUp() {
        dir = createTempDir()
        db = File(dir, "archive/archive.db")
        DeviceKey.resetForTests()
        DeviceKey.init(dir)
        DeviceKey.override = { phone }
    }

    @After fun tearDown() {
        DeviceKey.override = null
        DeviceKey.resetForTests()
        dir.deleteRecursively()
    }

    @Test fun createsOnceAndReturnsTheSameKeyAfterward() {
        val first = ArchiveKey.loadOrCreate(dir, db)
        val again = ArchiveKey.loadOrCreate(dir, db)
        assertArrayEquals(first, again)
        assertEquals(32, first.size)
    }

    @Test fun keyFileIsNeverStoredAsPlainBytes() {
        val key = ArchiveKey.loadOrCreate(dir, db)
        val stored = File(dir, ArchiveKey.FILE_NAME).readBytes()
        assertTrue(!stored.toString(Charsets.ISO_8859_1).contains(key.toString(Charsets.ISO_8859_1)))
    }

    @Test fun withoutThePhoneKeyNothingOpens() {
        DeviceKey.override = { null }
        assertThrows(SecureJson.Damaged::class.java) { ArchiveKey.loadOrCreate(dir, db) }
    }

    @Test fun wrongPhoneKeyFailsClosed() {
        ArchiveKey.loadOrCreate(dir, db)
        DeviceKey.override = { SecretKeySpec(ByteArray(32) { 9 }, "AES") }
        assertThrows(SecureJson.Damaged::class.java) { ArchiveKey.loadOrCreate(dir, db) }
    }

    @Test fun databaseWithoutItsKeyIsNeverRekeyed() {
        db.parentFile?.mkdirs()
        db.writeText("existing archive")
        assertThrows(SecureJson.Damaged::class.java) { ArchiveKey.loadOrCreate(dir, db) }
    }

}
