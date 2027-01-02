package org.ecangi.agent.iaaa.research

import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Steps that run together: bounded, in planned order, each with its own place in the saved journal. */
class ResearchLanesTest {
    @get:Rule val folder = TemporaryFolder()
    private val job = "123e4567-e89b-12d3-a456-426614174000"
    private fun journal(holds: () -> Boolean = { true }) =
        BackgroundResearchJournal(File(folder.root, "journal.json"), job, "v1", holds)
    private fun code(failure: Throwable?) = (failure as BackgroundResearchJournal.Blocked).code

    @Test fun resultsKeepThePlannedOrderAndNoMoreThanTheLimitRunAtOnce() = runBlocking {
        val now = AtomicInteger(); val most = AtomicInteger()
        val got = together(3, List(20) { i -> suspend {
            most.accumulateAndGet(now.incrementAndGet(), ::maxOf)
            delay((20L - i) % 5)
            now.decrementAndGet()
            i
        } })
        assertEquals((0 until 20).toList(), got)
        assertEquals(3, most.get())
    }

    @Test fun repliesInAnyOrderAreReplayedWithoutAskingAgain() = runBlocking {
        journal().initialize()
        for (lanes in listOf(4, 1)) {
            var asked = 0
            val cursor = journal().cursor()
            val got = together(lanes, List(5) { i -> suspend {
                cursor.perform("TOOL", "page $i") { asked++; delay(10L * (5 - i)); "text $i" }
            } })
            assertEquals(List(5) { "text $it" }, got)
            assertEquals("report", cursor.perform("MODEL", "all") { asked++; "report" })
            cursor.assertExhausted()
            assertEquals(if (lanes == 4) 6 else 0, asked)
        }
    }

    @Test fun afterACutOnlyTheStepsWithoutAReplyAreAskedAgain() = runBlocking {
        journal().initialize()
        val cut = runCatching {
            val cursor = journal().cursor()
            together(3, List(3) { i -> suspend {
                cursor.perform("TOOL", "page $i") { delay(20); if (i == 1) throw java.io.IOException("cut"); "text $i" }
            } })
        }.exceptionOrNull()
        assertEquals(BackgroundResearchJournal.INTERRUPTED, code(cut))
        val again = mutableListOf<Int>()
        val cursor = journal().cursor()
        val got = together(3, List(3) { i -> suspend { cursor.perform("TOOL", "page $i") { again += i; "text $i" } } })
        assertEquals(listOf("text 0", "text 1", "text 2"), got)
        assertEquals("What had arrived is not asked or paid for twice", listOf(1), again)
        cursor.assertExhausted()
    }

    @Test fun aProcessEndedInTheMiddleKeepsEveryPlaceAndStaysBounded() = runBlocking {
        journal().initialize()
        repeat(BackgroundResearchJournal.MAX_TRIES) {
            val both = CompletableDeferred<Unit>(); val started = AtomicInteger()
            val run = launch {
                val cursor = journal().cursor()
                together(2, List(4) { i -> suspend {
                    cursor.perform("TOOL", "page $i") {
                        if (started.incrementAndGet() == 2) both.complete(Unit)
                        CompletableDeferred<String>().await()
                    }
                } })
            }
            withTimeout(5_000) { both.await() }
            run.cancelAndJoin()
        }
        suspend fun all() = journal().cursor().let { cursor ->
            together(1, List(4) { i -> suspend { cursor.perform("TOOL", "page $i") { "text $i" } } })
        }
        assertEquals(BackgroundResearchJournal.OUTCOME_UNKNOWN, code(runCatching { all() }.exceptionOrNull()))
        journal().allowAnotherTry()
        assertEquals(List(4) { "text $it" }, all())
    }

    @Test fun whatOnlyTheOwnerCanSolveIsToldBeforeAnInterruptionAndNothingNewStarts() = runBlocking {
        journal().initialize()
        val started = AtomicInteger()
        val failure = runCatching {
            val cursor = journal().cursor()
            together(2, List(6) { i -> suspend {
                cursor.perform("MODEL", "question $i") {
                    started.incrementAndGet()
                    delay(20)
                    throw java.io.IOException(if (i == 1) "HTTP 402" else "reset")
                }
            } })
        }.exceptionOrNull()
        assertEquals(BackgroundResearchJournal.CREDIT, code(failure))
        assertEquals(2, started.get())
    }

    @Test fun aStepThatLostItsPermitWritesNothing() = runBlocking {
        journal().initialize()
        var holds = true
        val failure = runCatching {
            val cursor = journal { holds }.cursor()
            together(3, List(3) { i -> suspend { cursor.perform("TOOL", "page $i") { delay(20); holds = false
                "late" } } })
        }.exceptionOrNull()
        assertEquals("RESEARCH_LEASE_REVOKED", code(failure))
        var asked = 0
        val cursor = journal().cursor()
        together(1, List(3) { i -> suspend { cursor.perform("TOOL", "page $i") { asked++; "text" } } })
        assertEquals("No late reply was kept", 3, asked)
    }

    @Test fun anotherQuestionInASavedPlaceIsRefused() = runBlocking {
        journal().initialize()
        val first = journal().cursor()
        together(2, List(2) { i -> suspend { first.perform("TOOL", "page $i") { "text" } } })
        val other = journal().cursor()
        val failure = runCatching {
            together(2, List(2) { i -> suspend { other.perform("TOOL", "other $i") { error("must not leave") } } })
        }.exceptionOrNull()
        assertTrue(code(failure) == "RESEARCH_REPLAY_MISMATCH")
    }
}
