package org.ecangi.agent.security

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.MemoryEntity
import org.ecangi.agent.SovereignDatabase
import org.ecangi.agent.cleanv2.TaskCheckpoint
import org.ecangi.agent.cleanv2.TaskCheckpointDatabase
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.FileInputStream

/**
 * Real Android instrumentation, NOT Robolectric. Executes native SQLCipher and
 * AndroidKeyStore on an emulator/device. Fails CI on open, persist or reopen errors.
 */
@RunWith(AndroidJUnit4::class)
class SqlCipherRuntimeInstrumentedTest {
    private val app: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun productionSovereignRoomUsesNativeCipher() = runBlocking {
        val evidence = SqlCipherHealth.diagnose(app)
        assertTrue(evidence, evidence.contains("NON_PLAINTEXT_HEADER_CONFIRMED"))
        val dao = SovereignDatabase.get(app).dao()
        val id = "runtime-proof-" + System.nanoTime()
        dao.upsertMemory(MemoryEntity(id, "runtime_proof", "encrypted test payload", "instrumented_test", 1L))
        assertEquals("encrypted test payload", dao.memory(id)?.content)
    }

    @Test fun encryptedRoomPersistsAcrossCloseAndReopen() = runBlocking {
        val context = app
        val name = "sqlcipher-instrumented-" + System.nanoTime() + ".db"
        val id = "instrumented-fact"
        val first = Room.databaseBuilder(context, SovereignDatabase::class.java, name)
            .openHelperFactory(IgnacioEncryptedRoom.factory(context, "runtime_test"))
            .build()
        try {
            first.dao().upsertMemory(
                MemoryEntity(id, "approved_fact", "{\"key\":\"test\",\"value\":\"persisted\"}",
                    "device_test", 2L))
            assertNotNull(first.dao().memory(id))
        } finally {
            first.close()
        }
        val file = context.getDatabasePath(name)
        assertTrue("Encrypted DB must exist", file.isFile && file.length() > 16L)
        val header = ByteArray(16)
        FileInputStream(file).use { assertEquals(16, it.read(header)) }
        assertFalse("SQLite plaintext magic is forbidden", SqlCipherHealth.isPlaintextHeader(header))
        val reopened = Room.databaseBuilder(context, SovereignDatabase::class.java, name)
            .openHelperFactory(IgnacioEncryptedRoom.factory(context, "runtime_test"))
            .build()
        try {
            assertEquals("device_test", reopened.dao().memory(id)?.sourceId)
        } finally {
            reopened.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun checkpointDatabaseOpensWithSqlCipher() = runBlocking {
        val dao = TaskCheckpointDatabase.get(app).checkpoints()
        val id = "checkpoint-" + System.nanoTime()
        dao.upsert(TaskCheckpoint(id, "test task", "QUEUED"))
        assertEquals("QUEUED", dao.get(id)?.state)
        val file = app.getDatabasePath("clean_v2_task_checkpoints_encrypted.db")
        assertTrue("Encrypted checkpoint DB must exist", file.isFile && file.length() > 16L)
        val header = ByteArray(16)
        FileInputStream(file).use { assertEquals(16, it.read(header)) }
        assertFalse("Checkpoint must not have SQLite plaintext header",
            SqlCipherHealth.isPlaintextHeader(header))
    }
}
