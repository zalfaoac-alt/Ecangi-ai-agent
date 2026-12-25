package org.ecangi.agent.e2e

import org.ecangi.agent.iaaa.provider.get

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.deepmemory.BackupExtras
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.DynamicProviderBackup
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.deepmemory.PhoneTransferFile
import org.ecangi.agent.iaaa.provider.BackupModel
import org.ecangi.agent.iaaa.provider.DynamicProviderRegistry
import org.ecangi.agent.iaaa.provider.ModelExam
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class DynamicProviderRecoveryDeviceTest {
    @Test fun encryptedRecoveryRestoresMetadataOnlyAndRejectsReadableCopy() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        DeviceKey.init(context)
        val store = DynamicProviderRegistry(context)
        val model = BackupModel.of("Synthetic recovery provider", "https://recovery.invalid/v1", "synthetic/model", "1", "2")!!
        val fixture = store.qualify(store.add(model, "fake-only-test-credential", true), ModelExam.Result.PASSED, true)!!
        val file = File.createTempFile("dynamic-provider", ".eagle", context.cacheDir)
        val secret = java.util.UUID.randomUUID().toString()
        try {
            val extras = BackupExtras.export(BackupExtras.Stores.forApp(context))
            val rows = extras.getJSONArray(DynamicProviderBackup.FIELD)
            val row = (0 until rows.length()).map { rows.getJSONObject(it) }.single { it.getString("id") == fixture.id }
            val payload = JSONObject().put("format", "eagle-memory").put("version", 1)
                .put(BackupExtras.FIELD, JSONObject().put("v", 1).put(DynamicProviderBackup.FIELD, JSONArray().put(row)))
                .toString()
            assertFalse(payload.contains("fake-only-test-credential"))
            store.remove(fixture.id)
            file.writeText(payload)
            assertTrue(runCatching { MemoryBackup.restore(context, Uri.fromFile(file)) }.isFailure)
            assertNull(store.get(fixture.id))
            val sealed = PhoneTransferFile.seal(payload, secret.toCharArray())
            assertTrue(MemoryCrypto.isBackup(sealed))
            assertFalse(sealed.decodeToString().contains("recovery.invalid"))
            file.writeBytes(sealed)
            val result = MemoryBackup.restore(context, Uri.fromFile(file), secret.toCharArray(), transfer = true)
            assertTrue(result, result.contains("verified"))
            val restored = store.get(fixture.id)!!
            assertEquals(model, restored.model)
            assertEquals("", restored.credential)
            assertFalse(restored.enabled)
            assertFalse(restored.eligible)
            assertFalse(restored.paid)
            MemoryBackup.restore(context, Uri.fromFile(file), secret.toCharArray(), transfer = true)
            assertEquals(restored.revision, store.get(fixture.id)!!.revision)
        } finally { store.remove(fixture.id); file.delete() }
    }
}
