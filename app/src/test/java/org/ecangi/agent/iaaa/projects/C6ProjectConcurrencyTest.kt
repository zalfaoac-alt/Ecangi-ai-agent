package org.ecangi.agent.iaaa.projects

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** C6-AUD-03: transitions must be checked against the state being committed, not a stale read. */
class C6ProjectConcurrencyTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun simultaneousIdenticalTransitionsCanSucceedOnlyOnce() {
        val workers = 8
        val pool = Executors.newFixedThreadPool(workers)
        try {
            repeat(16) { round ->
                val file = File(tmp.root, "same-$round.json")
                val store = ProjectStore(file)
                val p = store.create("Synthetic project", "Synthetic objective", now = 1)
                val a = checkNotNull(store.addEntry(p.id, "action", "Synthetic action", now = 2))
                val barrier = CyclicBarrier(workers)
                val results = List(workers) {
                    pool.submit<Boolean> {
                        barrier.await(20, TimeUnit.SECONDS)
                        ProjectStore(file).markAction(p.id, a.id, ProjectStore.ActionState.EXECUTED, now = 3) != null
                    }
                }.map { it.get(30, TimeUnit.SECONDS) }
                assertEquals("Only one caller may advance PLANNED to EXECUTED; round $round", 1, results.count { it })
                assertEquals(ProjectStore.ActionState.EXECUTED, ProjectStore(file).all().single().entries.single().state)
            }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun competingExecutedAndVerifiedTransitionsNeverLeaveAnOlderState() {
        val pool = Executors.newFixedThreadPool(2)
        try {
            repeat(32) { round ->
                val file = File(tmp.root, "ordered-$round.json")
                val store = ProjectStore(file)
                val p = store.create("Synthetic project", "Synthetic objective", now = 1)
                val a = checkNotNull(store.addEntry(p.id, "action", "Synthetic action", now = 2))
                val barrier = CyclicBarrier(2)
                val states = listOf(ProjectStore.ActionState.EXECUTED, ProjectStore.ActionState.VERIFIED)
                val results = states.map { state ->
                    pool.submit<Boolean> {
                        barrier.await(20, TimeUnit.SECONDS)
                        ProjectStore(file).markAction(p.id, a.id, state, now = 3) != null
                    }
                }
                results.forEach { it.get(30, TimeUnit.SECONDS) }
                assertEquals("VERIFIED must not regress; round $round", ProjectStore.ActionState.VERIFIED,
                    ProjectStore(file).all().single().entries.single().state)
            }
        } finally {
            pool.shutdownNow()
        }
    }
}
