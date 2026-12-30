package org.ecangi.agent.iaaa.deepmemory

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackupSnapshotTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var phone: FakePhone
    private val synthetic = "My name is SnapshotFixture"

    @Before fun start() { phone = FakePhone(tmp.root); phone.start() }
    @After fun stop() = FakePhone.stop()

    @Test fun noCredentialRefusesWritingButTheLocalSnapshotRetainsAStoredFact() = runBlocking {
        DeepMemory.rememberWords(phone, synthetic)
        assertTrue(MemoryWriteHealth.problems().isEmpty())
        val snapshot: JSONObject = requireNotNull(BackupSnapshot.snapshot(phone))
        assertTrue(snapshot.getJSONArray("facts").toString().contains("SnapshotFixture"))
        assertFalse(BackupSnapshot.writeCopies(phone, everywhere = true))
        val ledger = BackupLedger(phone)
        assertEquals(BackupProblem.NO_CREDENTIAL, ledger.problem)
        assertNull(ledger.phone.newest())
    }
}
