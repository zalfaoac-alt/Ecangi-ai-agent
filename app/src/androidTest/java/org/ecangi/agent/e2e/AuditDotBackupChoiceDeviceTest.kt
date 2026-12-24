package org.ecangi.agent.e2e

import android.content.Context
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.iaaa.deepmemory.BackupLedger
import org.ecangi.agent.iaaa.deepmemory.BackupRun
import org.ecangi.agent.iaaa.deepmemory.BackupTarget
import org.ecangi.agent.iaaa.deepmemory.Credential
import org.ecangi.agent.iaaa.deepmemory.KeyWrap
import org.ecangi.agent.iaaa.deepmemory.RecoveryCode
import org.ecangi.agent.iaaa.deepmemory.RecoveryKeyring
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.file.Files

/** Independent audit: an owner destination change cannot report a copy that was never written. */
@RunWith(AndroidJUnit4::class)
class AuditDotBackupChoiceDeviceTest {
    @Test fun newlyChosenDestinationCannotMakeAnUnwrittenBackupReportSuccess() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = app.getSharedPreferences("dot-audit-backup-choice", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val dir = Files.createTempDirectory(app.cacheDir.toPath(), "dot-audit-backup-choice").toFile()
        try {
            val deviceKey = KeyWrap.newKey()
            val keyring = RecoveryKeyring(object : RecoveryKeyring.Saved {
                private var text: String? = null
                override fun read() = text
                override fun write(text: String) = true.also { this.text = text }
                override fun earlier() = null
            }) { deviceKey }.also { it.set(Credential.CODE_ONE, RecoveryCode.create().toCharArray()) }
            val ledger = BackupLedger(prefs, dir, app)
            val snapshot = JSONObject().put("format", "eagle-memory").put("version", 1).put("exported", 1)
                .put("facts", JSONArray()).put("summaries", JSONObject()).put("sessions", JSONArray()).toString()
            val saved = BackupRun.write(ledger, checkNotNull(keyring.state()), snapshot, everywhere = true) { record ->
                ledger.choose(BackupTarget.FOLDER, listOf(Uri.parse("content://dot.audit.synthetic/new")))
                record()
                true
            }
            assertEquals(0L, ledger.status(BackupTarget.FOLDER).okAt)
            assertFalse("new external destination was never written", saved)
        } finally {
            prefs.edit().clear().commit()
            dir.deleteRecursively()
        }
    }
}
