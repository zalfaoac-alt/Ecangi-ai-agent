package org.ecangi.agent.iaaa.archive

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** Fault injection on the emulator: WAL, corruption, interrupted transactions, concurrency, restart duplicates. */
class ArchiveFaultTest {
    private val dir: File get() = InstrumentationRegistry.getInstrumentation().targetContext.filesDir
    private val key = ByteArray(32) { (it * 5 + 1).toByte() }
    private val needle = "wzplaintextprobe5519"
    private fun fresh(name: String) = File(dir, "fault/$name-${System.nanoTime()}.db")
    private fun rec(i: Int, body: String = "fault record $i owner note") =
        ArchiveRecord.create("fault:$i", "message", body, i.toLong(), i.toLong(), id = "f-$i")

    @Test fun walFileExistsDuringWritesAndHoldsNoPlaintext() {
        val file = fresh("wal")
        val wal = File(file.path + "-wal")
        ArchiveStore.open(file, key).use { s ->
            s.insertAll(listOf(rec(1, "probe $needle written while the transaction is open")))
            assertTrue("WAL file must exist while the archive is open", wal.exists())
            assertTrue("WAL file must be non-empty after a write", wal.length() > 0)
            assertFalse("needle in WAL", wal.readBytes().toString(Charsets.ISO_8859_1).contains(needle))
        }
        assertFalse("needle in database after close", file.readBytes().toString(Charsets.ISO_8859_1).contains(needle))
        file.delete(); wal.delete(); File(file.path + "-shm").delete()
    }

    @Test fun interruptedBatchRollsBackEverythingInIt() {
        val file = fresh("rollback")
        ArchiveStore.open(file, key).use { s ->
            val batch = listOf(rec(1), rec(2), ArchiveRecord.create("fault:s", "message", "my password: hunter22", 3L, 3L), rec(4))
            assertThrows(IllegalArgumentException::class.java) { s.insertAll(batch) }
            assertEquals("no record of an interrupted batch may remain", 0L, s.count())
        }
        file.delete()
    }

    @Test fun corruptedPageFailsClosedAndTheFileIsKept() {
        val file = fresh("corrupt")
        ArchiveStore.open(file, key).use { s -> s.insertAll((1..200).map { rec(it) }) }
        val before = file.length()
        // Corrupt every page after the first (a single small patch can land on an unused page and go unnoticed).
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(4096L)
            val junk = ByteArray(4096) { 0x5A }
            while (raf.filePointer < raf.length()) raf.write(junk, 0, minOf(junk.size.toLong(), raf.length() - raf.filePointer).toInt())
        }
        assertThrows(Exception::class.java) {
            ArchiveStore.open(file, key).use { s -> s.count(); s.search("owner", 5) }
        }
        assertTrue("a corrupted archive must be kept, not deleted", file.exists())
        assertEquals("a corrupted archive must not be rewritten", before, file.length())
        file.delete()
    }

    @Test fun duplicateIsRefusedAfterRestart() {
        val file = fresh("restart-dup")
        ArchiveStore.open(file, key).use { assertEquals(1, it.insertAll(listOf(rec(7)))) }
        ArchiveStore.open(file, key).use { s ->
            assertEquals("same source and same content after restart must not be stored twice", 0, s.insertAll(listOf(rec(7).copy(id = "again"))))
            assertEquals(1L, s.count())
        }
        file.delete()
    }

    @Test fun concurrentWriterAndReaderKeepIntegrity() {
        val file = fresh("concurrent")
        val errors = CopyOnWriteArrayList<Throwable>()
        ArchiveStore.open(file, key).use { s ->
            val writer = thread {
                try { (1..2000).chunked(50).forEach { chunk -> s.insertAll(chunk.map { rec(it, "concurrent record $it owner note") }) } }
                catch (t: Throwable) { errors += t }
            }
            val reader = thread {
                try { repeat(300) { s.search("concurrent owner", 10); s.count() } }
                catch (t: Throwable) { errors += t }
            }
            writer.join(); reader.join()
            assertTrue("errors during concurrent access: $errors", errors.isEmpty())
            assertEquals(2000L, s.count())
        }
        file.delete()
    }
}
