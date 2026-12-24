package org.ecangi.agent.e2e

import android.net.Uri
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.iaaa.deepmemory.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Uses the isolated test provider and preferences, never the owner's data. */
@RunWith(AndroidJUnit4::class)
class GptRecoveryIndependenceDeviceTest {
    @Test fun selectingTheSameFolderTwiceDoesNotMakeTwoIndependentCopies() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("gpt-memory-audit", 0)
        val root = File(context.cacheDir, "gpt-memory-audit")
        val resolver = context.contentResolver
        val authority = Uri.parse("content://${FakeDocuments.AUTHORITY}")
        prefs.edit().clear().commit()
        root.deleteRecursively()
        resolver.call(authority, "test:wipe", null, Bundle.EMPTY)
        try {
            val ledger = BackupLedger(prefs, root, context)
            val same = FakeDocuments.tree("one-physical-folder")
            ledger.choose(BackupTarget.FOLDER, listOf(same))
            ledger.choose(BackupTarget.SECOND_FOLDER, listOf(same))
            val phone = KeyWrap.newKey()
            val ring = RecoveryKeyring(object : RecoveryKeyring.Saved {
                private var saved: String? = null
                override fun read() = saved
                override fun write(text: String) = true.also { saved = text }
                override fun earlier() = null
            }, { phone })
            val pass = "synthetic passphrase"
            val code = RecoveryCode.create()
            assertTrue(ring.set(Credential.PASSPHRASE, pass.toCharArray()))
            assertTrue(ring.set(Credential.CODE_ONE, code.toCharArray()))
            val json = JSONObject().put("format", "eagle-memory").put("version", 1).put("exported", 1)
                .put("facts", JSONArray().put(JSONObject().put("id", "f1").put("text", "synthetic record")))
                .put("summaries", JSONObject()).put("sessions", JSONArray()).toString()
            BackupRun.write(ledger, checkNotNull(ring.state()), json, everywhere = true)
            assertEquals(Credential.PASSPHRASE, RecoveryRehearsal.run(ring, ledger.phone, pass.toCharArray()))
            assertEquals(Credential.CODE_ONE, RecoveryRehearsal.run(ring, ledger.phone, code.toCharArray()))
            val s = checkNotNull(ring.state())
            val targets = BackupTarget.entries.associateWith(ledger::status)
            val missing = RecoveryReadiness.missing(s.credentials, s.verified, targets, ledger.problem, System.currentTimeMillis())
            assertTrue("the same provider tree is one destination, not two independent copies", Missing.SECOND_COPY in missing)
        } finally {
            prefs.edit().clear().commit()
            root.deleteRecursively()
            resolver.call(authority, "test:wipe", null, Bundle.EMPTY)
        }
    }
}
