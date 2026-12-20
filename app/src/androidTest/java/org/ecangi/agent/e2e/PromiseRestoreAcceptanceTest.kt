package org.ecangi.agent.e2e

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.promises.PromiseKind
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.PromiseStatus
import org.ecangi.agent.iaaa.promises.PromiseStore
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PromiseRestoreAcceptanceTest {
    @Test fun lostPromiseAfterExtrasCannotBeReportedAsVerifiedAndSameArchiveResumes() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val id = UUID.randomUUID().toString().replace("-", "")
        val promise = PromiseRecord(
            id, PromiseKind.OWED_TO_OWNER, "Synthetic peer", "peer@example.test",
            "I will send the draft.", null, "thread_$id", "message_$id",
            "I will send the draft.", 1, PromiseStatus.OPEN
        )
        val store = PromiseStore(context.filesDir)
        val before = store.load()
        val file = File(context.filesDir, PromiseStore.FILE_NAME)
        val backup = File(context.cacheDir, "promises-$id.eagle")
        fun passphrase() = "synthetic promise restore fixture".toCharArray()
        val salt = MemoryCrypto.newSalt()
        val payload = JSONObject(
            """{"format":"eagle-memory","version":2,"explicit_notes":{"active":[],"trash":[]},"extras":{"v":1}}"""
        )
        payload.getJSONObject("extras").put("promises", PromiseStore.encode(listOf(promise)))
        val key = MemoryCrypto.passphraseKey(passphrase(), salt)
        backup.writeBytes(MemoryBackup.seal(key, salt, payload.toString()))
        val uri = Uri.fromFile(backup)
        var injected = false
        try {
            MemoryBackup.afterStage = { stage ->
                if (stage == "ledgers and settings") {
                    val restored = store.load()
                    assertTrue(promise in restored)
                    SecureJson.write(file, PromiseStore.encode(restored.filterNot { it.id == id }).toString())
                    injected = true
                }
            }
            val failure = runCatching { MemoryBackup.restore(context, uri, passphrase()) }.exceptionOrNull()
            assertTrue("fault must run after extras", injected)
            assertTrue("unexpected restore result: $failure", failure is SecureJson.Damaged &&
                failure.message.orEmpty().contains("could not be verified") &&
                failure.message.orEmpty().contains("promises"))
            assertTrue(MemoryBackup.restorePending(context))
            assertFalse(MemoryBackup.autoBackup(context))
            assertEquals(before, store.load())

            MemoryBackup.afterStage = null
            val result = MemoryBackup.restore(context, uri, passphrase())
            assertTrue(result, result.contains("completed and verified"))
            assertFalse(MemoryBackup.restorePending(context))
            assertEquals(before + promise, PromiseStore(context.filesDir).load())
            assertTrue(MemoryCrypto.isSealed(file.readBytes()))
            SecureJson.write(file, PromiseStore.encode(before).toString())
        } finally {
            MemoryBackup.afterStage = null
            MemoryBackup.holdIfPending(context)
            backup.delete()
        }
    }
}
