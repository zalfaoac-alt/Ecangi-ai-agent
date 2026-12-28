package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.deepmemory.CommitGate
import org.ecangi.agent.iaaa.deepmemory.atomicReplace
import org.ecangi.agent.iaaa.modules.ModuleAuditLog
import org.ecangi.agent.iaaa.selfimprove.FailureLog
import org.ecangi.agent.iaaa.selfimprove.ImprovementProposals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

/** REL-12, REL-13: several objects over one file, writes that fail half way, and files that appear only when whole. */
class SharedStoreFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    /** [each] runs [times] times on each of [WRITERS] threads that start together. */
    private fun together(times: Int, each: (writer: Int, turn: Int) -> Unit) {
        val start = CountDownLatch(1)
        val failures = java.util.concurrent.ConcurrentLinkedQueue<Throwable>()
        val all = List(WRITERS) { w ->
            thread { start.await(); repeat(times) { t -> runCatching { each(w, t) }.onFailure(failures::add) } }
        }
        start.countDown()
        all.forEach { it.join() }
        assertTrue(failures.joinToString(), failures.isEmpty())
    }

    @Test fun `every model client counts into the one usage file and nothing is lost`() {
        val file = File(tmp.root, "usage.json")
        val day = LocalDate.of(2026, 12, 26)
        val ledgers = List(WRITERS) { UsageLedger(file) }
        together(TURNS) { w, _ -> ledgers[w].add(day, UsageLedger.Day(1, 10, 5, 2)) }
        val n = (WRITERS * TURNS).toLong()
        assertEquals(UsageLedger.Day(n, n * 10, n * 5, n * 2), UsageLedger(file).day(day))
        assertEquals(listOf("usage.json"), tmp.root.list()!!.toList())
    }

    @Test fun `failures logged by several owners of the log at once are all kept`() {
        val file = File(tmp.root, "log.json")
        val logs = List(WRITERS) { FailureLog(file) }
        together(TURNS) { w, t -> assertTrue(logs[w].record(FailureLog.Kind.TOOL_FAILURE, "tool-$w", "$w/$t")) }
        val kept = FailureLog(file).all().map { it.example }
        assertEquals(WRITERS * TURNS, kept.size)
        assertEquals(kept.size, kept.toSet().size)
    }

    @Test fun `decisions made on two screens at once are both kept`() {
        val file = File(tmp.root, "decisions.json")
        val screens = List(WRITERS) { ImprovementProposals.Decisions(file) }
        together(TURNS) { w, t -> screens[w].set("$w-$t", ImprovementProposals.Status.entries.first()) }
        assertEquals(WRITERS * TURNS, ImprovementProposals.Decisions(file).all().size)
    }

    @Test fun `an event that could not be kept says so and leaves the log as it was`() {
        val file = File(tmp.root, "log.json")
        val log = FailureLog(file)
        assertTrue(log.record(FailureLog.Kind.TOOL_FAILURE, "a", "first"))
        val before = file.readBytes()
        File(tmp.root, "log.json.tmp").mkdir()   // the write cannot begin
        File(tmp.root, "log.json.tmp/x").writeText("x")
        assertFalse(log.record(FailureLog.Kind.TOOL_FAILURE, "a", "second"))
        assertArrayEquals(before, file.readBytes())
        assertEquals(listOf("first"), log.all().map { it.example })
    }

    @Test fun `a refused or broken replacement leaves the old file and nothing beside it`() {
        val file = File(tmp.root, "store").apply { writeText("old") }
        assertFalse(atomicReplace(file, "new".toByteArray(), CommitGate { false }))
        assertThrows(IOException::class.java) {
            atomicReplace(file, "new".toByteArray(), CommitGate { throw IOException("No space left on device") })
        }
        assertEquals("old", file.readText())
        assertEquals(listOf("store"), tmp.root.list()!!.toList())
        assertTrue(atomicReplace(file, "new".toByteArray()))
        assertEquals("new", file.readText())
    }

    @Test fun `two writers of one file never mix their bytes`() {
        val file = File(tmp.root, "store")
        val texts = List(WRITERS) { w -> "$w".repeat(20_000) }
        together(TURNS) { w, _ -> atomicReplace(file, texts[w].toByteArray()) }
        assertTrue(file.readText() in texts)
        assertEquals(listOf("store"), tmp.root.list()!!.toList())
    }

    @Test fun `a new file is seen only when it is whole`() {
        val target = File(tmp.root, "report.txt")
        StorageRecovery.land(target) { half ->
            half.writeText("first half")
            assertFalse("nobody may meet the unfinished file under its name", target.exists())
            half.appendText(", second half")
        }
        assertEquals("first half, second half", target.readText())
        assertEquals(listOf("report.txt"), tmp.root.list()!!.toList())
    }

    @Test fun `an error, even of memory, half way through a new file leaves nothing`() {
        val target = File(tmp.root, "report.txt")
        assertThrows(IOException::class.java) {
            StorageRecovery.land(target) { it.writeText("half"); throw IOException("No space left on device") }
        }
        assertThrows(OutOfMemoryError::class.java) {
            StorageRecovery.land(target) { it.writeText("half"); throw OutOfMemoryError() }
        }
        assertTrue(tmp.root.list()!!.isEmpty())
    }

    @Test fun `a new file never takes the name of one that is there`() {
        val target = File(tmp.root, "report.txt").apply { writeText("his") }
        assertThrows(java.nio.file.FileAlreadyExistsException::class.java) {
            StorageRecovery.land(target) { it.writeText("other") }
        }
        assertEquals("his", target.readText())
        assertEquals(listOf("report.txt"), tmp.root.list()!!.toList())
    }

    @Test fun `what a crash left unfinished is removed and nothing else`() {
        fun made(name: String, at: Long) = File(tmp.root, name).apply { writeText("x"); setLastModified(at) }
        made(".pending-1.tmp", 1_000_000)
        made(".pending-2.tmp", 9_000_000)   // being written now
        made("pending-3.tmp", 1_000_000)
        made("report.txt", 1_000_000)
        assertEquals(1, StorageRecovery.sweepUnfinished(listOf(tmp.root, File(tmp.root, "none")), before = 5_000_000))
        assertEquals(setOf(".pending-2.tmp", "pending-3.tmp", "report.txt"), tmp.root.list()!!.toSet())
    }

    @Test fun `a cleanup pass never removes an actively written staging file even if its clock is old`() {
        val target = File(tmp.root, "completed.txt")
        StorageRecovery.land(target) { active ->
            active.writeText("entire synthetic file")
            assertTrue(active.setLastModified(1L))
            StorageRecovery.sweepUnfinished(listOf(tmp.root), before = 5_000_000L)
        }
        assertEquals("entire synthetic file", target.readText())
    }

    @Test fun `a vanished staging file cannot be recreated empty and reported as complete`() {
        val target = File(tmp.root, "completed.txt")
        val attempt = runCatching {
            StorageRecovery.land(target) { staging ->
                staging.writeText("synthetic content")
                assertTrue(staging.delete())
            }
        }
        assertTrue(attempt.isFailure)
        assertFalse(target.exists())
    }

    @Test fun `two completed producers cannot both acquire the same name`() {
        val target = File(tmp.root, "same.txt")
        val ready = java.util.concurrent.CyclicBarrier(2)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            val jobs = listOf("writer one", "writer two").map { words ->
                pool.submit<Boolean> {
                    runCatching { StorageRecovery.land(target) { staging ->
                        staging.writeText(words)
                        ready.await(5, java.util.concurrent.TimeUnit.SECONDS)
                    } }.isSuccess
                }
            }
            assertEquals(1, jobs.count { it.get(10, java.util.concurrent.TimeUnit.SECONDS) })
            assertTrue(target.readText() in listOf("writer one", "writer two"))
            assertEquals(listOf("same.txt"), tmp.root.list()!!.toList())
        } finally { pool.shutdownNow() }
    }

    @Test fun `a line cut by a crash does not take the next one with it`() {
        val file = File(tmp.root, "audit.jsonl")
        val log = ModuleAuditLog(file)
        log.append("radar", "enable", ModuleAuditLog.Outcome.SUCCESS)
        file.appendText("{\"time\":12,\"modu")
        log.append("radar", "disable", ModuleAuditLog.Outcome.SUCCESS)
        assertEquals(listOf("enable", "disable"), ModuleAuditLog(file).read().map { it.action })
    }

    private companion object {
        const val WRITERS = 4
        const val TURNS = 25
    }
}
