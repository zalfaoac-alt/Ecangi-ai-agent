package org.ecangi.agent.iaaa.archive

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Encrypted archive on the emulator (SQLCipher + FTS5). Thresholds are fixed in docs/DEEP_MEMORY_EXECUTION_STATUS.md
 * before the run. These numbers are emulator (x86_64) numbers, NOT the Realme C67 (ARM64).
 */
class ArchiveStoreTest {
    private val dir: File get() = InstrumentationRegistry.getInstrumentation().targetContext.filesDir
    private val key = ByteArray(32) { (it * 7 + 3).toByte() }
    private val needle = "zxqvorbitalneedle7741"
    private fun fresh(name: String) = File(dir, "archtest/$name-${System.nanoTime()}.db")

    private fun siblings(file: File) = listOf(file, File(file.path + "-wal"), File(file.path + "-shm"), File(file.path + "-journal"))
        .filter { it.exists() }

    private fun rec(i: Int, body: String = "record $i about the car and the project note") =
        ArchiveRecord.create("chat:$i", "message", body, validAt = i.toLong(), recordedAt = i.toLong(), id = "id-$i")

    @Test fun roundTripSearchWithHostileWordsAndNoPlaintextOnDisk() {
        val file = fresh("rt")
        ArchiveStore.open(file, key).use { s ->
            val body = "my $needle-note شو اسم القهوة is here"
            assertEquals(1, s.insertAll(listOf(ArchiveRecord.create("chat:x", "message", body, 1L, 1L, id = "x"))))
            assertEquals(body, s.get("x")!!.body)
            assertTrue(s.verify("x"))
            // A hyphen separates two words: both must be present ("$needle" and "note").
            assertEquals(1, s.search("$needle-note", 5).size)
            // Operators are plain words, never syntax: no exception, and no match since "NEAR" and "OR" are not in the text.
            assertEquals(0, s.search("NEAR(\"$needle\") OR * ^", 5).size)
            assertEquals(0, s.search("\"\" : ( ) NOT", 5).size)
            assertEquals(1, s.search("شو اسم القهوة \"$needle\"", 5).size)
        }
        siblings(file).forEach { f -> assertFalse("plaintext in ${f.name}", f.readBytes().toString(Charsets.ISO_8859_1).contains(needle)) }
        file.delete()
    }

    @Test fun duplicatesAreRefusedAndCorrectionsKeepTheEarlierRecord() {
        val file = fresh("dup")
        ArchiveStore.open(file, key).use { s ->
            assertEquals(1, s.insertAll(listOf(rec(1))))
            assertEquals(0, s.insertAll(listOf(rec(1).copy(id = "other-id"))))
            assertEquals(1L, s.count())
            val fix = ArchiveRecord.create("chat:1", "message", "the car is green", 2L, 2L, supersedes = "id-1", id = "fix-1")
            assertEquals(1, s.insertAll(listOf(fix)))
            assertNotNull(s.get("id-1"))
            assertEquals("id-1", s.get("fix-1")!!.supersedes)
        }
        file.delete()
    }

    @Test fun secretLookingContentIsRefused() {
        val file = fresh("sec")
        ArchiveStore.open(file, key).use { s ->
            assertThrows(IllegalArgumentException::class.java) {
                s.insertAll(listOf(ArchiveRecord.create("chat:s", "message", "my password: hunter22", 1L, 1L)))
            }
            assertEquals(0L, s.count())
        }
        file.delete()
    }

    @Test fun logicalDeleteHidesThenPurgeRemovesTheTextFromDisk() {
        val file = fresh("del")
        val gone = "purgedneedlewordaaa"
        ArchiveStore.open(file, key).use { s ->
            s.insertAll(listOf(rec(1), ArchiveRecord.create("chat:p", "message", "secret note $gone", 2L, 2L, id = "p")))
            assertTrue(s.logicalDelete("p"))
            assertNull(s.get("p"))
            assertEquals(0, s.search(gone, 5).size)
            assertTrue(s.purge("p"))
            assertFalse(s.purge("p"))
        }
        siblings(file).forEach { f -> assertFalse("purged text still in ${f.name}", f.readBytes().toString(Charsets.ISO_8859_1).contains(gone)) }
        file.delete()
    }

    @Test fun wrongKeyFailsClosedAndTheFileSurvives() {
        val file = fresh("wrong")
        ArchiveStore.open(file, key).use { it.insertAll(listOf(rec(1))) }
        val bad = ByteArray(32) { 1 }
        assertThrows(Exception::class.java) { ArchiveStore.open(file, bad) }
        ArchiveStore.open(file, key).use { assertEquals(1L, it.count()) }
        file.delete()
    }

    @Test fun restartRecoveryKeepsEveryRecord() {
        val file = fresh("restart")
        ArchiveStore.open(file, key).use { it.insertAll((1..300).map { i -> rec(i) }) }
        ArchiveStore.open(file, key).use { s ->
            assertEquals(300L, s.count())
            assertEquals("record 150 about the car and the project note", s.get("id-150")!!.body)
            assertTrue(s.verify("id-299"))
        }
        file.delete()
    }

    @Test fun tenThousandRecordsWithinTheFixedThresholds() {
        val file = fresh("bench")
        val words = listOf("car", "project", "note", "القهوة", "médecin", "voiture", "rendez", "coffee")
        val all = (1..10_000).map { i -> rec(i, "record $i ${words[i % words.size]} ${words[(i / 3) % words.size]} topic${i % 50} owner note") }

        val insertStart = System.nanoTime()
        ArchiveStore.open(file, key).use { s -> all.chunked(500).forEach { s.insertAll(it) } }
        val insertMs = (System.nanoTime() - insertStart) / 1_000_000

        val openStart = System.nanoTime()
        ArchiveStore.open(file, key).use { s ->
            val openMs = (System.nanoTime() - openStart) / 1_000_000
            assertEquals(10_000L, s.count())

            val times = ArrayList<Long>()
            for (q in 0 until 200) {
                val word = if (q % 2 == 0) "topic${q % 50}" else words[q % words.size]
                val t0 = System.nanoTime()
                s.search(word, 10)
                times += (System.nanoTime() - t0) / 1_000_000
            }
            times.sort()
            val p50 = times[100]; val p95 = times[190]; val p99 = times[198]
            Log.i("ArchiveBench", "emulator insert10k=${insertMs}ms open=${openMs}ms search p50=$p50 p95=$p95 p99=$p99 ms file=${file.length()} bytes")

            assertTrue("insert took ${insertMs} ms, limit 120000", insertMs < 120_000)
            assertTrue("open took ${openMs} ms, limit 3000", openMs < 3_000)
            assertTrue("search p95 $p95 ms, limit 250", p95 < 250)
            assertTrue("search p99 $p99 ms, limit 500", p99 < 500)
        }
        file.delete()
    }
}
