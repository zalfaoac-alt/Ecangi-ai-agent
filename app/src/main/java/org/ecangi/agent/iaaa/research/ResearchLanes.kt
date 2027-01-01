package org.ecangi.agent.iaaa.research

import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** The place of one step among the steps planned with it; the journal keeps its reply there. */
internal class ResearchLane(val batch: Batch, val index: Int) : AbstractCoroutineContextElement(Key) {
    /** [base]: where the journal put the first of them; set by the journal, once. */
    class Batch(val size: Int) { var base: Int? = null }

    companion object Key : CoroutineContext.Key<ResearchLane> {
        /** The most steps of one batch: no more than this many can be without a reply in the journal. */
        const val MOST = 16
    }
}

/**
 * Runs independent steps, at most [lanes] at a time, and gives their results in the order of [work]. When one fails no
 * further one starts, those under way end first (what was paid for is kept), and then the failure is thrown.
 */
internal suspend fun <T> together(lanes: Int, work: List<suspend () -> T>): List<T> = when {
    work.size > ResearchLane.MOST -> work.chunked(ResearchLane.MOST).flatMap { together(lanes, it) }
    lanes <= 1 || work.size <= 1 -> {
        val batch = ResearchLane.Batch(work.size)
        work.mapIndexed { i, step -> withContext(ResearchLane(batch, i)) { step() } }
    }
    else -> sideBySide(lanes, work)
}

private suspend fun <T> sideBySide(lanes: Int, work: List<suspend () -> T>): List<T> {
    val batch = ResearchLane.Batch(work.size)
    val gate = Semaphore(lanes)
    val failed = AtomicBoolean()
    val ended = supervisorScope {
        work.mapIndexed { i, step ->
            async(ResearchLane(batch, i)) {
                gate.withPermit {
                    if (failed.get()) null else runCatching { step() }.onFailure { failed.set(true) }
                }
            }
        }.awaitAll()
    }
    currentCoroutineContext().ensureActive()
    val failures = ended.mapNotNull { it?.exceptionOrNull() }
    if (failures.isNotEmpty()) throw failures.minBy(::urgency)
    return ended.map { checkNotNull(it).getOrThrow() }
}

/** What only the owner can solve is told before a mere interruption, which the next run repairs by itself. */
private fun urgency(failure: Throwable): Int = when {
    failure !is BackgroundResearchJournal.Blocked -> 1
    failure.code == BackgroundResearchJournal.INTERRUPTED -> 2
    else -> 0
}
