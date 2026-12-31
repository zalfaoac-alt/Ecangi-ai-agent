package org.ecangi.agent.iaaa.research

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Deterministic replay witnesses: a completed external operation is not dispatched again. */
class BackgroundResearchJournalTest {
    @get:Rule val temporary = TemporaryFolder()
    private val job = "123e4567-e89b-12d3-a456-426614174000"
    private val file get() = File(temporary.root, "journal.json")
    private fun journal(holds: () -> Boolean = { true }) =
        BackgroundResearchJournal(file, job, "v1", holds)

    @Test fun restartReplaysCompletedResultAndOnlyDispatchesTheNextOperation() = runBlocking {
        var calls = 0
        journal().initialize()
        val first = journal().cursor()
        assertEquals("model receipt", first.perform("MODEL", "exact request") { calls++; "model receipt" })
        val afterRestart = journal().cursor()
        assertEquals("model receipt", afterRestart.perform("MODEL", "exact request") {
            calls++; "should never dispatch"
        })
        assertEquals("web receipt", afterRestart.perform("WEB", "exact query") { calls++; "web receipt" })
        assertEquals(2, calls)
        val third = journal().cursor()
        assertEquals("model receipt", third.perform("MODEL", "exact request") { error("replayed wire") })
        assertEquals("web receipt", third.perform("WEB", "exact query") { error("replayed wire") })
    }

    @Test fun uncertainDispatchIsNeverRepeatedAutomaticallyAfterRestart() = runBlocking {
        journal().initialize()
        var calls = 0
        val interrupted = runCatching {
            journal().cursor().perform("MODEL", "paid request") {
                calls++
                throw CancellationException("simulated process interruption after dispatch")
            }
        }
        assertTrue(interrupted.isFailure)
        val resumed = runCatching {
            journal().cursor().perform("MODEL", "paid request") { calls++; "duplicate" }
        }
        assertTrue(resumed.exceptionOrNull() is BackgroundResearchJournal.Blocked)
        assertEquals(1, calls)
    }

    @Test fun changedRequestOrWorkflowVersionCannotReplayOldEvidence() = runBlocking {
        journal().initialize()
        journal().cursor().perform("WEB", "query for country A") { "receipt A" }
        var calls = 0
        val different = runCatching {
            journal().cursor().perform("WEB", "query for country B") { calls++; "receipt B" }
        }
        assertTrue(different.exceptionOrNull() is BackgroundResearchJournal.Blocked)
        val version = runCatching {
            BackgroundResearchJournal(file, job, "v2") { true }.cursor()
                .perform("WEB", "query for country A") { calls++; "receipt B" }
        }
        assertTrue(version.exceptionOrNull() is BackgroundResearchJournal.Blocked)
        assertEquals(0, calls)
    }

    @Test fun revokedLeasePreventsFirstDispatchAndRejectsLateCompletion() = runBlocking {
        journal().initialize()
        var held = true
        var calls = 0
        val first = journal { held }.cursor()
        val late = runCatching {
            first.perform("MODEL", "request") {
                calls++
                held = false
                "late answer"
            }
        }
        assertTrue(late.isFailure)
        val refused = runCatching {
            journal { held }.cursor().perform("MODEL", "request") { calls++; "duplicate" }
        }
        assertTrue(refused.isFailure)
        assertEquals(1, calls)
    }

    @Test fun damagedCurrentJournalCannotBeReinitializedOrReplayAPreviousSnapshot() = runBlocking {
        journal().initialize()
        var calls = 0
        journal().cursor().perform("MODEL", "request") { calls++; "complete" }
        file.writeText("corrupted fixture bytes")
        val result = runCatching { journal().cursor().perform("MODEL", "request") { calls++; "duplicate" } }
        assertTrue(result.exceptionOrNull() is BackgroundResearchJournal.Blocked)
        assertTrue(runCatching { journal().initialize() }.isFailure)
        assertEquals("corrupted fixture bytes", file.readText())
        assertEquals(1, calls)
    }

    @Test fun missingCurrentWithPreviousJournalCannotStartAnEmptyHistory() = runBlocking {
        journal().initialize()
        journal().cursor().perform("MODEL", "request") { "complete" }
        assertTrue(File(file.path + ".prev").isFile)
        assertTrue(file.delete())
        assertTrue(runCatching { journal().initialize() }.isFailure)
        assertTrue(runCatching { journal().cursor().perform("MODEL", "request") {
            error("previous snapshot must never permit dispatch")
        } }.exceptionOrNull() is BackgroundResearchJournal.Blocked)
    }
}
