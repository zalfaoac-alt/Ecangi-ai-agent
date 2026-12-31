package org.ecangi.agent.e2e

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.UsageLedger
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.deepmemory.SqliteVault
import org.ecangi.agent.iaaa.deepmemory.VaultInstaller
import org.ecangi.agent.iaaa.deepmemory.VaultRouting
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate
import java.util.UUID

/**
 * C1 closure (C1-AUD-02, 04, 05, 06) on the emulator's real SQLite database and Keystore key. A separate directory and
 * separate databases: the app's own memory is never touched. Synthetic data only.
 */
@RunWith(AndroidJUnit4::class)
class C1VaultDeviceTest {
    private val ctx: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = File(ctx.cacheDir, "c1-" + UUID.randomUUID()).apply { mkdirs() }
    private val dbA = "c1_vault_a_" + UUID.randomUUID().toString().take(8) + ".db"
    private val dbB = "c1_vault_b_" + UUID.randomUUID().toString().take(8) + ".db"
    private val notes get() = File(root, "sovereign_memory.json")
    private val day = LocalDate.parse("2026-12-01")

    @After fun tearDown() {
        SecureJson.unresolved = emptySet(); SecureJson.vaultForeign = false; SecureJson.setAside = null; SecureJson.recovered = null
        SecureJson.vault = null; SecureJson.unavailableRoot = null   // install() only runs when nothing is installed
        VaultInstaller.install(ctx)   // the app's own vault and state again
        ctx.deleteDatabase(dbA); ctx.deleteDatabase(dbB); root.deleteRecursively()
    }

    /** Reads as every store does: the record must parse, so a damaged body falls back to its previous version. */
    private fun parsed(file: File): String? { var out: String? = null; SecureJson.read(file) { out = org.json.JSONObject(it).toString() }; return out }

    private fun damaged(block: () -> Any?) = runCatching(block).exceptionOrNull() is SecureJson.Damaged

    private fun start(db: String): VaultInstaller.Health {
        SecureJson.vault = null; SecureJson.vaultDamaged = false; SecureJson.vaultAuthority = false; SecureJson.acknowledgedAt = 0
        return VaultInstaller.installWith(root) { VaultInstaller.Opened(SqliteVault.open(ctx, db, root), false) }
    }

    private fun startWithNotes(): VaultInstaller.Health = start(dbA).also {
        MemoryStore(notes).save(listOf(SovereignMemory.Entry("1", "city", "Beirut", 1)))
    }

    @Test fun aForeignRealDatabaseWithValidRecordsIsNeverRead() {
        assertEquals(VaultInstaller.Health.OK, startWithNotes())
        val paris = SecureJson.encode("""[{"id":"9","key":"city","value":"Paris","timestamp":9}]""")
        SqliteVault.open(ctx, dbB, root).storeAll(mapOf("sovereign_memory.json" to paris,
            VaultRouting.IDENTITY to "another-phone".toByteArray()))
        assertEquals(VaultInstaller.Health.DAMAGED, start(dbB))
        assertTrue(damaged { MemoryStore(notes).load() })
        assertTrue(damaged { SecureJson.storedBytes(notes) })
        assertTrue(damaged { SecureJson.write(notes, "[]") })
        assertTrue(SqliteVault.open(ctx, dbB, root).load("sovereign_memory.json")!!.body.contentEquals(paris))
        assertEquals(VaultInstaller.Health.DAMAGED, start(dbA))
        VaultInstaller.acceptFreshStart()
        assertEquals("Beirut", MemoryStore(notes).load().single().value)
        // The foreign database again: starting afresh on it starts empty; its records are kept aside, never adopted.
        assertEquals(VaultInstaller.Health.DAMAGED, start(dbB))
        VaultInstaller.acceptFreshStart()
        assertTrue(MemoryStore(notes).load().isEmpty())
        assertTrue(SqliteVault.open(ctx, dbB, root).lastAsideAt("sovereign_memory.json") != null)
        assertEquals(VaultInstaller.Health.OK, start(dbB)); assertTrue(MemoryStore(notes).load().isEmpty())
    }

    @Test fun aDeletedOrZeroLengthRealDatabaseIsALossNeverANewEmptyMemory() {
        assertEquals(VaultInstaller.Health.OK, startWithNotes())
        ctx.deleteDatabase(dbA)                                       // SQLite creates a new, empty one
        assertEquals(VaultInstaller.Health.DAMAGED, start(dbA))
        assertTrue(damaged { MemoryStore(notes).load() })
        assertEquals("after another restart", VaultInstaller.Health.DAMAGED, start(dbA))
        VaultInstaller.acceptFreshStart()
        ctx.deleteDatabase(dbA)
        ctx.getDatabasePath(dbA).writeBytes(ByteArray(0))             // a zero-length file
        assertEquals(VaultInstaller.Health.DAMAGED, start(dbA))
        assertTrue(damaged { MemoryStore(notes).load() })
    }

    @Test fun anUnreadableOldRecordKeepsTheRealMigrationOpen() {
        notes.writeText("""[{"id":"1","key":"city","value":"Beirut","timestamp":1}]""")
        val usage = File(root, "usage.json").apply { writeText("{broken") }
        assertEquals(VaultInstaller.Health.OK, start(dbA))
        assertNull(SecureJson.vault!!.load("usage.json"))
        assertTrue(damaged { SecureJson.write(usage, "{}") })
        assertEquals("{broken", usage.readText())
        assertNull(UsageLedger(usage).day(day))
        assertEquals("Beirut", MemoryStore(notes).load().single().value)
        start(dbA)
        assertNull(SecureJson.vault!!.load("usage.json")); assertEquals("{broken", usage.readText())
        usage.writeText("""{"2026-12-01":{"calls":7,"input":0,"cached":0,"output":0}}""")
        assertEquals(VaultInstaller.Health.OK, start(dbA))
        assertEquals(7L, UsageLedger(usage).day(day)!!.calls)
        assertFalse(usage.exists())
    }

    @Test fun usagePeriodUsesOneCoherentEncryptedSnapshotAndRefusesUnavailableRead() {
        assertEquals(VaultInstaller.Health.OK, start(dbA))
        val file = File(root, "usage.json")
        val ledger = UsageLedger(file)
        val today = LocalDate.now()
        val prior = UsageLedger.Day(2, 30, 4, 6)
        ledger.add(today, prior)
        val body = SecureJson.vault!!.load("usage.json")!!.body.copyOf()
        val key = requireNotNull(DeviceKey.get())
        val old = DeviceKey.override
        try {
            var reads = 0
            DeviceKey.override = { if (++reads == 1) key else null }
            val (day, month) = ledger.measuredPeriod(today)
            assertEquals(UsageLedger.Measured(prior, true), day)
            assertEquals(prior, month)
            assertEquals("exactly one successful decrypt", 1, reads)
            val unavailable = ledger.measuredPeriod(today)
            assertFalse(unavailable.first.complete)
            assertTrue(unavailable.second.partial)
            assertTrue(ledger.month(today).partial)
            assertTrue(body.contentEquals(SecureJson.vault!!.load("usage.json")!!.body))
        } finally {
            DeviceKey.override = old
        }
        assertEquals(VaultInstaller.Health.OK, start(dbA))
        assertEquals(prior, ledger.measuredPeriod(today).second)
    }

    @Test fun acceptedFreshStartDoesNotTurnAnIncompleteMonthIntoACompleteTotal() {
        assertEquals(VaultInstaller.Health.OK, start(dbA))
        val file = File(root, "usage.json")
        val today = LocalDate.now()
        val ledger = UsageLedger(file)
        val prior = UsageLedger.Day(2, 30, 4, 6)
        ledger.add(today, prior)
        val vault = requireNotNull(SecureJson.vault)
        val body = vault.load("usage.json")!!.body.copyOf()
        vault.setAside("usage.json", "synthetic loss")
        val aside = vault.asideRows().first { it.name == "usage.json" }
        VaultInstaller.acceptFreshStart()
        val after = today.plusDays(1).takeIf { it.month == today.month } ?: today
        ledger.add(after, prior)
        if (after != today) assertTrue(ledger.measuredDay(after).complete)
        assertEquals(prior.copy(partial = true), ledger.month(today))
        assertEquals(UsageLedger.Day(0, 0, 0, 0), ledger.month(today.plusMonths(1)))
        assertTrue(body.contentEquals(requireNotNull(vault.asideBody(aside.id))))
    }

    private fun marks() = root.listFiles().orEmpty().filter { it.name.startsWith("usage.json.uncounted-") }

    @Test fun anInFlightUsageAttemptSurvivesTemporaryKeystoreRefusalInTheRealVault() {
        assertEquals(VaultInstaller.Health.OK, start(dbA))
        val usageFile = File(root, "usage.json")
        assertTrue(SecureJson.isRouted(usageFile))
        val today = LocalDate.now()
        val prior = UsageLedger.Day(2, 30, 4, 6)
        UsageLedger(usageFile).add(today, prior)
        val before = SecureJson.vault!!.load("usage.json")!!.body
        assertTrue(MemoryCrypto.isSealed(before))
        val keyOverride = DeviceKey.override
        val failure = java.io.IOException("synthetic transport before headers")
        val calls = java.util.concurrent.atomic.AtomicInteger()
        var durableAtDispatch: ByteArray? = null
        val client = okhttp3.OkHttpClient.Builder().addInterceptor(UsageLedger(usageFile)).addInterceptor {
            calls.incrementAndGet()
            durableAtDispatch = SecureJson.vault!!.load("usage.json")!!.body
            assertTrue(MemoryCrypto.isSealed(durableAtDispatch!!))
            assertFalse(before.contentEquals(durableAtDispatch!!))
            assertFalse(UsageLedger(usageFile).measuredDay(today).complete)
            DeviceKey.override = { null }
            throw failure
        }.build()
        try {
            val thrown = runCatching {
                client.newCall(okhttp3.Request.Builder().url("https://example.invalid").build()).execute().close()
            }.exceptionOrNull()
            assertTrue(thrown === failure)
            assertEquals(1, calls.get())
            assertTrue(durableAtDispatch!!.contentEquals(SecureJson.vault!!.load("usage.json")!!.body))
            assertFalse(UsageLedger(usageFile).measuredDay(today).complete)
            // The usage record only informs him: while it cannot be written his question still goes out, and a
            // durable mark says that the day is not fully counted. The money limit is refused in SpendMeter.
            assertTrue(marks().isEmpty())
            val second = runCatching {
                client.newCall(okhttp3.Request.Builder().url("https://example.invalid").build()).execute().close()
            }.exceptionOrNull()
            assertTrue(second === failure)
            assertEquals("an unavailable record never stops an answer", 2, calls.get())
            assertEquals("the uncounted call left its mark", 1, marks().size)
            assertTrue("the record itself stays as it was", durableAtDispatch!!.contentEquals(SecureJson.vault!!.load("usage.json")!!.body))
        } finally {
            DeviceKey.override = keyOverride
        }
        // Reopen the isolated real database and read through the real encrypted store; no app data or keys changed.
        assertEquals(VaultInstaller.Health.OK, start(dbA))
        val reopened = UsageLedger(usageFile)
        assertEquals(prior.copy(partial = true), reopened.measuredDay(today).day)
        assertFalse(reopened.measuredDay(today).complete)
        assertFalse(usageFile.exists())
        assertFalse(reopened.exportDays().getJSONObject(today.toString()).has("pending"))
    }

    @Test fun aWriteOverARecoveredRealRecordKeepsTheLastGoodVersion() {
        start(dbA)
        val facts = File(root, "deepmemory/facts.json")
        SecureJson.write(facts, """{"v":1}"""); SecureJson.write(facts, """{"v":2}""")
        fun corruptBody() = SQLiteDatabase.openDatabase(ctx.getDatabasePath(dbA).path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("UPDATE docs SET body = ? WHERE name = ?",
                arrayOf<Any>(MemoryCrypto.seal(DeviceKey.get()!!, "{broken".toByteArray()), "deepmemory/facts.json"))
        }
        corruptBody()
        assertEquals("""{"v":1}""", parsed(facts))
        SecureJson.write(facts, """{"v":3}""")
        var row = SecureJson.vault!!.load("deepmemory/facts.json")!!
        assertEquals("""{"v":3}""", SecureJson.decode(row.body))
        assertEquals("""{"v":1}""", SecureJson.decode(row.prev!!))
        SQLiteDatabase.openDatabase(ctx.getDatabasePath(dbA).path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT COUNT(*) FROM aside WHERE name = ?", arrayOf("deepmemory/facts.json")).use { c ->
                c.moveToFirst(); assertEquals("the damaged body is kept", 1, c.getInt(0))
            }
        }
        assertNull("not a record awaiting the owner", SecureJson.lastAsideAt(facts))
        SecureJson.write(facts, """{"v":4}""")
        row = SecureJson.vault!!.load("deepmemory/facts.json")!!
        assertEquals("""{"v":3}""", SecureJson.decode(row.prev!!))
        corruptBody()
        assertEquals("""{"v":3}""", parsed(facts))
    }
}
