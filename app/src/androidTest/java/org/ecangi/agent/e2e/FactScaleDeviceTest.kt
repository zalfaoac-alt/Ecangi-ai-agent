package org.ecangi.agent.e2e

import android.util.Log
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.json.JSONObject
import javax.crypto.KeyGenerator
import org.ecangi.agent.iaaa.deepmemory.FactDatabase
import org.ecangi.agent.iaaa.deepmemory.FactIndex
import org.ecangi.agent.iaaa.deepmemory.FactRow
import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.ecangi.agent.iaaa.deepmemory.RowFactBackend
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.deepmemory.SqlFactTable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The real SQLCipher database on a real Android runtime, with the owner's scale target of 1,000,000 facts. */
@RunWith(AndroidJUnit4::class)
class FactScaleDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val total = InstrumentationRegistry.getArguments().getString("facts")?.toIntOrNull() ?: 1_000_000

    private fun say(text: String) = Log.i("FACTSCALE", text)

    private fun fresh(name: String): File = File(context.cacheDir, name).also { it.deleteRecursively(); it.mkdirs() }

    private fun fact(i: Int) = FactStore.Fact("id-$i", "fact $i about topic${i % 1000} word${i % 97} item$i",
        if (i % 50_000 == 0) FactStore.Kind.PROFILE else FactStore.Kind.FACT, 1L, 1L)

    private inline fun <T> timed(label: String, block: () -> T): T {
        val t = System.nanoTime()
        return block().also { say("$label: ${(System.nanoTime() - t) / 1_000_000} ms") }
    }

    private fun fill(table: SqlFactTable, count: Int) {
        var from = 0
        while (from < count) {
            val to = minOf(count, from + 5_000)
            table.write((from until to).map { FactRow.of(fact(it)) }, emptyList(), markMigrated = false)
            from = to
        }
    }

    @Test fun aMillionFactsStayQuickToAskAndSafeToChange() {
        val dir = fresh("factscale")
        val port = FactDatabase.openPort(dir, key)
        val table = SqlFactTable(port)
        timed("insert $total facts") { fill(table, total) }
        say("file size: ${File(dir, "eagle_facts.db").length() / 1_000_000} MB")
        assertEquals(total.toLong(), table.count())
        assertEquals("ok", port.query("PRAGMA integrity_check", emptyArray())[0][0])

        val store = FactStore(File(dir, "facts.json"), RowFactBackend(FlaggedDone(table)) { emptyList() })
        timed("count") { assertEquals(total.toLong(), store.count()) }
        timed("profile") { assertTrue(store.profile().isNotEmpty()) }
        timed("get by id") { assertEquals("fact 777 about topic777 word1 item777", store.get("id-777")!!.text) }
        val added = timed("add one fact") { store.add("owns a quasar telescope", FactStore.Kind.FACT) }!!
        timed("add the same words again (found, not added)") { assertEquals(added.id, store.add("Owns a quasar telescope", FactStore.Kind.FACT)!!.id) }
        val backend = RowFactBackend(FlaggedDone(table)) { emptyList() }
        timed("step: slotted") { backend.matching(FactIndex.SLOTTED, "") }
        timed("step: same subject (empty slot)") { backend.matching(FactIndex.SLOT, "") }
        timed("step: doubts of one fact") { backend.matching(FactIndex.DOUBTS, "id-1") }
        timed("step: search") { backend.search("\"quasar\" OR \"telescope\"", 200) }
        timed("step: by id") { backend.byId("") }
        FactIndex.values().forEach { index ->
            val plan = port.query("EXPLAIN QUERY PLAN SELECT body FROM facts WHERE ${index.where} ORDER BY seq", arrayOf("x"))
            say("plan ${index.name}: " + plan.joinToString(" | ") { it.last().toString() })
        }
        val started = System.nanoTime()
        timed("question working set") {
            val seen = store.working("quasar telescope").map { it.text }
            assertTrue("owns a quasar telescope" in seen)
            assertTrue(seen.size < 2_000)
        }
        assertTrue("a question must take under 500 ms", (System.nanoTime() - started) / 1_000_000 < 500)
        timed("trash and restore") { assertTrue(store.trash(added.id)); assertTrue(store.restore(added.id)) }
        assertEquals((total + 1).toLong(), store.count())
    }

    @Test fun aCrashInTheMiddleOfAWriteLeavesTheFactsAsTheyWere() {
        val dir = fresh("factcrash")
        val port = FactDatabase.openPort(dir, key)
        val table = SqlFactTable(port)
        fill(table, 20_000)
        val image = fresh("factcrash-image")
        runCatching {
            port.transaction {
                (20_000 until 60_000).chunked(5_000).forEach { part ->
                    table.write(part.map { FactRow.of(fact(it)) }, emptyList(), markMigrated = false)
                }
                // What a killed process leaves behind: the files as they are while the write is still open.
                dir.listFiles()!!.filter { it.name.startsWith("eagle_facts.db") || it.name == "facts-key.enc" }
                    .forEach { it.copyTo(File(image, it.name), overwrite = true) }
                throw SecureJson.Damaged("the process was killed")
            }
        }
        assertEquals(20_000L, table.count())
        val reopened = FactDatabase.openPort(image, key)
        assertEquals("ok", reopened.query("PRAGMA integrity_check", emptyArray())[0][0])
        assertEquals(20_000L, SqlFactTable(reopened).count())
    }

    @Test fun backupAndRestoreOfAHundredThousandFactsLoseNothing() {
        val count = minOf(total, 100_000)
        val dir = fresh("factbackup")
        val table = SqlFactTable(FactDatabase.openPort(dir, key))
        fill(table, count)
        val source = FactStore(File(dir, "facts.json"), RowFactBackend(FlaggedDone(table)) { emptyList() })
        val backup = timed("backup (toJson) of $count facts") { source.toJson() }
        assertEquals(count, backup.length())
        val target = fresh("factrestore")
        val other = FactStore(File(target, "facts.json"), RowFactBackend(SqlFactTable(FactDatabase.openPort(target, key))) { emptyList() })
        assertEquals(count, timed("restore (mergeFrom)") { other.mergeFrom(backup) })
        assertEquals(count.toLong(), other.count())
        assertEquals(0, timed("restore again (nothing new)") { other.mergeFrom(backup) })
    }


    // Dedicated fresh-emulator acceptance: exercise the actual encrypted owner-transfer API, not only toJson/mergeFrom.
    @Test fun productionEncryptedTransferRoundTripsOneMillionFacts() = runBlocking<Unit> {
        DeviceKey.init(context)
        val source = DeepMemory.facts(context)
        assertTrue("Fresh emulator with readable memory required", source.healthy())
        assertEquals("Do not seed a populated profile", 0L, source.count())
        val count = 1_000_000
        val prefix = "scale-transfer-" + java.util.UUID.randomUUID() + "-"
        val port = FactDatabase.openPort(context.applicationContext.noBackupFilesDir, requireNotNull(DeviceKey.get()))
        val table = SqlFactTable(port)
        val archive = File.createTempFile("scale-transfer-", ".eagle", context.cacheDir)
        val passphrase = "synthetic scale transfer pass"
        fun expected(i: Int) = fact(i).copy(id = prefix + i)
        fun deleteFixtureRows() {
            for (from in 0 until count step 5_000) {
                val to = minOf(count, from + 5_000)
                table.write(emptyList(), (from until to).map { prefix + it }, markMigrated = false)
            }
        }
        try {
            for (from in 0 until count step 5_000) {
                val to = minOf(count, from + 5_000)
                table.write((from until to).map { FactRow.of(expected(it)) }, emptyList(), markMigrated = false)
            }
            assertEquals(count.toLong(), source.count())
            MemoryBackup.exportTransfer(context, Uri.fromFile(archive), passphrase.toCharArray())
            assertTrue("No verified encrypted archive was created", archive.length() > 0L)
            deleteFixtureRows()
            assertEquals(0L, source.count())
            val report = MemoryBackup.restore(context, Uri.fromFile(archive), passphrase.toCharArray(), transfer = true)
            assertTrue("Production restore must verify the transfer", report.contains("verified"))
            assertEquals(count.toLong(), source.count())
            var seen = 0
            table.forEachBody { body ->
                val actual = FactStore.decode(JSONObject(body))
                assertTrue(actual.id.startsWith(prefix))
                val index = actual.id.removePrefix(prefix).toInt()
                assertTrue(index in 0 until count)
                assertEquals(expected(index), actual)
                seen++
            }
            assertEquals(count, seen)
            assertEquals("ok", port.query("PRAGMA integrity_check", emptyArray())[0][0])
        } finally {
            // Remove only this test's generated IDs, never another profile's records.
            deleteFixtureRows()
            archive.delete()
        }
    }

    @Test fun aWrongDeviceKeyNeverReplacesTheAuthoritativeFactsKey() {
        val dir = fresh("factkey-wrong")
        val original = SqlFactTable(FactDatabase.openPort(dir, key))
        fill(original, 5)
        val keyFile = File(dir, "facts-key.enc")
        val sealed = keyFile.readBytes()
        val wrong = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        assertTrue("Wrong device key must refuse to open authoritative memory",
            runCatching { FactDatabase.openPort(dir, wrong) }.isFailure)
        assertTrue("Wrong device key must not replace the only sealed passphrase",
            sealed.contentEquals(keyFile.readBytes()))
        val reopened = FactDatabase.openPort(dir, key)
        assertEquals("ok", reopened.query("PRAGMA integrity_check", emptyArray())[0][0])
        assertEquals(5L, SqlFactTable(reopened).count())
    }

    @Test fun aMissingFactsKeyNeverCreatesAReplacementOverAnExistingDatabase() {
        val dir = fresh("factkey-missing")
        val original = SqlFactTable(FactDatabase.openPort(dir, key))
        fill(original, 5)
        val keyFile = File(dir, "facts-key.enc")
        val sealed = keyFile.readBytes()
        assertTrue(keyFile.delete())
        try {
            assertTrue("Missing key must refuse to open authoritative memory",
                runCatching { FactDatabase.openPort(dir, key) }.isFailure)
            assertTrue("An existing database cannot acquire a new unrelated passphrase", !keyFile.exists())
        } finally {
            // Restore the test fixture's own original sealed key, never a real profile key.
            keyFile.writeBytes(sealed)
        }
        val reopened = FactDatabase.openPort(dir, key)
        assertEquals("ok", reopened.query("PRAGMA integrity_check", emptyArray())[0][0])
        assertEquals(5L, SqlFactTable(reopened).count())
    }

    /** The import step is not under test here: the table counts as already imported. */
    private class FlaggedDone(private val inner: SqlFactTable) : org.ecangi.agent.iaaa.deepmemory.FactTable by inner {
        override fun migrated() = true
    }
}
