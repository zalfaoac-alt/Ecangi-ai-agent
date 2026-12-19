package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import javax.crypto.KeyGenerator

class PromiseStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Before fun setUp() { DeviceKey.override = { key } }
    @After fun tearDown() { DeviceKey.override = null }

    @Test fun recordsSurviveReopenEncryptedAndDedupeKeepsOwnerDisposition() {
        val record = sample()
        val store = PromiseStore(folder.root)
        assertEquals(1, store.merge(listOf(record)))
        assertTrue(store.setStatus(record.id, PromiseStatus.DONE))
        assertEquals(0, store.merge(listOf(record.copy(id = "reissued", what = " I  will send\tthe file. "))))

        val file = File(folder.root, PromiseStore.FILE_NAME)
        assertTrue(MemoryCrypto.isSealed(file.readBytes()))
        assertFalse(file.readBytes().decodeToString().contains(record.evidenceQuote))
        assertEquals(listOf(record.copy(status = PromiseStatus.DONE)), PromiseStore(folder.root).load())
        assertFalse(store.setStatus("unknown", PromiseStatus.DISMISSED))
    }

    @Test fun secretsAreRejectedBeforeAnyRecordIsWritten() {
        val words = listOf("Verification code: " + "129" + "847", List(4) { "1111" }.joinToString(" "))
        val store = PromiseStore(folder.root)
        words.forEach { evidence ->
            val unsafe = sample().copy(evidenceQuote = evidence)
            assertFalse(PromiseStore.isPersistable(unsafe))
            assertTrue(runCatching { store.merge(listOf(sample(), unsafe)) }.isFailure)
        }
        assertEquals(emptyList<PromiseRecord>(), store.load())
        assertFalse(File(folder.root, PromiseStore.FILE_NAME).exists())
    }

    @Test fun pendingRestoreDoesNotAllowNormalWrites() {
        val store = PromiseStore(folder.root)
        assertEquals(1, store.merge(listOf(sample())))
        val held = SecureJson.restoreHeld
        SecureJson.restoreHeld = true
        try {
            assertTrue(runCatching { store.setStatus(sample().id, PromiseStatus.DONE) }.isFailure)
            assertEquals(PromiseStatus.OPEN, store.load().single().status)
        } finally {
            SecureJson.restoreHeld = held
        }
    }

    private fun sample() = PromiseRecord(
        "p1", PromiseKind.OWED_BY_OWNER, "A Reader", "reader@example.invalid", "I will send the file.",
        LocalDate.parse("2026-12-21"), "thread-a", "message-a", "I will send the file.", 1L
    )
}
