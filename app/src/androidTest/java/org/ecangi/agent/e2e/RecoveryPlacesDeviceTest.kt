package org.ecangi.agent.e2e

import android.net.Uri
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.iaaa.deepmemory.BackupEnvelope
import org.ecangi.agent.iaaa.deepmemory.BackupHistory
import org.ecangi.agent.iaaa.deepmemory.BackupLedger
import org.ecangi.agent.iaaa.deepmemory.BackupTarget
import org.ecangi.agent.iaaa.deepmemory.CloudPlace
import org.ecangi.agent.iaaa.deepmemory.Credential
import org.ecangi.agent.iaaa.deepmemory.FolderPlace
import org.ecangi.agent.iaaa.deepmemory.KeyWrap
import org.ecangi.agent.iaaa.deepmemory.MemoryBackupSlots
import org.ecangi.agent.iaaa.deepmemory.RecoveryCode
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

/** Folders and cloud files through Android's own resolver, in another app's process. */
@RunWith(AndroidJUnit4::class)
class RecoveryPlacesDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val id = KeyWrap.random(BackupEnvelope.ID_BYTES)
    private val key = KeyWrap.newKey()
    private val code = RecoveryCode.create()
    private val header = BackupEnvelope.Header(id, listOf(KeyWrap.wrap(id, Credential.CODE_ONE,
        checkNotNull(RecoveryCode.normalize(code.toCharArray())), key)))

    private fun tell(what: String, arg: String? = null) {
        context.contentResolver.call(Uri.parse("content://${FakeDocuments.AUTHORITY}"), "test:$what", arg, Bundle.EMPTY)
    }

    private fun sealed(time: Long) = MemoryBackupSlots.sealed(key, header, JSONObject().put("format", "eagle-memory")
        .put("version", 1).put("exported", time).put("facts", JSONArray()).put("summaries", JSONObject())
        .put("sessions", JSONArray()).toString())

    private fun exported(bytes: ByteArray?) =
        JSONObject(String(BackupEnvelope.open(code.toCharArray(), checkNotNull(bytes)).plain)).getLong("exported")

    @Before fun clean() = tell("wipe")
    @After fun leaveClean() = tell("wipe")

    @Test fun aFolderKeepsTwoRotatingCopiesAndADatedOne() {
        fun place() = FolderPlace(context, FakeDocuments.tree("folder"))
        (1L..3L).forEach { assertTrue(MemoryBackupSlots.save(key, header, sealed(it), place())) }
        assertTrue(BackupHistory.keep(id, sealed(3), place(), LocalDate.of(2026, 12, 23)))
        val (a, b) = MemoryBackupSlots.names(id)
        assertEquals(setOf(a, b, BackupHistory.name(id, LocalDate.of(2026, 12, 23))), place().names())
        assertEquals(3L, exported(place().read(a)))
        assertEquals("the copy before the last one is untouched", 2L, exported(place().read(b)))
        place().delete(a)
        assertEquals(null, place().read(a))
    }

    @Test fun aCloudAppsTwoFilesRotateAndAnOfflineProviderChangesNothing() {
        val first = FakeDocuments.document("cloud/a")
        val second = FakeDocuments.document("cloud/b")
        // Empty, as just created by the cloud app.
        listOf(first, second).forEach { context.contentResolver.openOutputStream(it, "wt")!!.close() }
        fun place() = CloudPlace(context, id, first, second)
        (1L..2L).forEach { assertTrue(MemoryBackupSlots.save(key, header, sealed(it), place())) }
        val before = MemoryBackupSlots.names(id).associateWith { place().read(it) }
        assertEquals(setOf(1L, 2L), before.values.map(::exported).toSet())
        tell("offline", "1")
        assertTrue(runCatching { MemoryBackupSlots.save(key, header, sealed(3), place()) }.isFailure)
        tell("offline", "0")
        before.forEach { (name, bytes) -> assertArrayEquals(bytes, place().read(name)) }
    }
    /** The two rotating slots must never point to the same writable document. */
    @Test fun aliasedCloudSlotsNeverReplaceTheOnlyGoodCopy() {
        val same = FakeDocuments.document("cloud/only")
        val good = sealed(1)
        context.contentResolver.openOutputStream(same, "wt")!!.use { it.write(good) }

        val accepted = runCatching {
            MemoryBackupSlots.save(key, header, sealed(2), CloudPlace(context, id, same, same))
        }.getOrDefault(false)
        val after = context.contentResolver.openInputStream(same)!!.use { it.readBytes() }
        assertTrue("alias accepted=$accepted, previous good copy unchanged=${good.contentEquals(after)}",
            !accepted && good.contentEquals(after))
    }

    /** Choosing one file for both copies is refused, and the choice he made before goes on being used. */
    @Test fun oneCloudFileChosenTwiceLeavesTheEarlierChoiceInPlace() {
        val prefs = context.getSharedPreferences("recovery-places-test", android.content.Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        try {
            val ledger = BackupLedger(prefs, context.cacheDir, context)
            val pair = listOf(FakeDocuments.document("cloud/a"), FakeDocuments.document("cloud/b"))
            ledger.choose(BackupTarget.CLOUD, pair)
            ledger.record(BackupTarget.CLOUD, true, 7)
            val same = FakeDocuments.document("cloud/only")
            assertTrue(runCatching { ledger.choose(BackupTarget.CLOUD, listOf(same, same)) }.isFailure)
            assertEquals(pair, ledger.uris(BackupTarget.CLOUD))
            assertEquals(7L, ledger.status(BackupTarget.CLOUD).okAt)
        } finally { prefs.edit().clear().commit() }
    }
}
