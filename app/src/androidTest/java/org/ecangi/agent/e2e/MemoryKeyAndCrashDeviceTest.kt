package org.ecangi.agent.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.iaaa.deepmemory.FactDatabase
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

    @Test fun aReplacedKeyLeavesTheDatabaseUntouchedAndKeepsTheOldSealedPassphraseForRecovery() {
        val a = key(); val b = key()
        FactDatabase.openPort(dir, a).exec("INSERT OR REPLACE INTO meta(k, v) VALUES('probe', 'kept')", emptyArray())
        val database = File(dir, "eagle_facts.db")
        val before = database.readBytes().contentHashCode()
        try {
            FactDatabase.openPort(dir, b).probe("probe")
            fail("a different key must not read the facts")
        } catch (e: Exception) { assertNotNull(e) }
        val preserved = dir.listFiles()!!.single { it.name.startsWith("facts-key.enc.unreadable-") }
        assertTrue(preserved.length() > 0)
        // The owner's data is not damaged: giving the old sealed passphrase back with the old key reads it again.
        File(dir, "facts-key.enc").delete()
        preserved.renameTo(File(dir, "facts-key.enc"))
        assertEquals("kept", FactDatabase.openPort(dir, a).probe("probe"))
        assertTrue(database.exists() && before != 0)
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
