package org.ecangi.agent.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.FactDatabase
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.deepmemory.SqlPort
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * The real SQLCipher facts database in a throwaway folder: a different memory key never opens or damages the data,
 * and a batch cut short by a crash leaves nothing half-written.
 */
@RunWith(AndroidJUnit4::class)
class MemoryKeyAndCrashDeviceTest {
    private val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "mem-" + UUID.randomUUID()).also { it.mkdirs() }

    @After fun clean() { dir.deleteRecursively() }

    private fun key(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private fun SqlPort.probe(name: String) = query("SELECT v FROM meta WHERE k = ?", arrayOf(name)).firstOrNull()?.get(0)?.toString()

    /** The phone's own key store, not a key in memory: Android 8 and 9 dropped the middle of a long record. */
    @Test fun aLongRecordComesBackWholeFromThePhonesKeyStore() {
        val phone = requireNotNull(DeviceKey.apply { init(dir.parentFile!!.parentFile!!.resolve("files")) }.get())
        listOf(1, 65_536, 65_537, 131_073, 200_000, 3_000_001).forEach { size ->
            val plain = ByteArray(size) { (it % 251).toByte() }
            assertTrue("$size bytes", plain.contentEquals(MemoryCrypto.open(phone, MemoryCrypto.seal(phone, plain))))
        }
    }

    @Test fun aReplacedKeyLeavesTheDatabaseUntouchedAndKeepsTheOldSealedPassphraseForRecovery() {
        val a = key(); val b = key()
        FactDatabase.openPort(dir, a).exec("INSERT OR REPLACE INTO meta(k, v) VALUES('probe', 'kept')", emptyArray())
        val database = File(dir, "eagle_facts.db")
        val sealed = File(dir, "facts-key.enc")
        val before = database.readBytes()
        val sealedBefore = sealed.readBytes()
        assertTrue(before.isNotEmpty() && sealedBefore.isNotEmpty())
        try {
            FactDatabase.openPort(dir, b).probe("probe")
            fail("a different key must not read the facts")
        } catch (e: Exception) { assertNotNull(e) }
        // The authority must be unchanged in place, not moved aside or regenerated.
        assertTrue(sealed.isFile)
        org.junit.Assert.assertArrayEquals(sealedBefore, sealed.readBytes())
        org.junit.Assert.assertArrayEquals(before, database.readBytes())
        assertTrue(dir.listFiles()!!.none { it.name.startsWith("facts-key.enc.unreadable-") })
        assertEquals("kept", FactDatabase.openPort(dir, a).probe("probe"))
        assertTrue(database.exists())
    }

    @Test fun missingAuthoritativeKeyDoesNotRegenerateOrModifyExistingDatabase() {
        val a = key()
        FactDatabase.openPort(dir, a).exec("INSERT OR REPLACE INTO meta(k, v) VALUES('probe', 'kept')", emptyArray())
        val sealed = File(dir, "facts-key.enc")
        val original = sealed.readBytes()
        val database = File(dir, "eagle_facts.db")
        val before = database.readBytes()
        assertTrue(sealed.delete()) // synthetic fixture only
        try {
            FactDatabase.openPort(dir, a)
            fail("an existing database cannot be opened by regenerating its missing key")
        } catch (e: Exception) { assertNotNull(e) }
        assertTrue(!sealed.exists())
        org.junit.Assert.assertArrayEquals(before, database.readBytes())
        sealed.writeBytes(original)
        assertEquals("kept", FactDatabase.openPort(dir, a).probe("probe"))
    }

    @Test fun aBatchThatDiesHalfWayLeavesNoPartialRowsAndEarlierDataSurvives() {
        val a = key()
        val port = FactDatabase.openPort(dir, a)
        port.exec("INSERT OR REPLACE INTO meta(k, v) VALUES('before', 'committed')", emptyArray())
        try {
            port.transaction {
                port.exec("INSERT OR REPLACE INTO meta(k, v) VALUES('half', 'one')", emptyArray())
                port.exec("INSERT OR REPLACE INTO meta(k, v) VALUES('half2', 'two')", emptyArray())
                throw IllegalStateException("process killed mid-batch")
            }
            fail("the interrupted batch must surface its failure")
        } catch (e: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) { assertNotNull(e) }
        val reopened = FactDatabase.openPort(dir, a)
        assertEquals("committed", reopened.probe("before"))
        assertEquals(null, reopened.probe("half"))
        assertEquals(null, reopened.probe("half2"))
    }
}
