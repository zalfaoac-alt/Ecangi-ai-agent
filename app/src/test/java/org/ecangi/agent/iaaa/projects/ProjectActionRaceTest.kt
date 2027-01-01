package org.ecangi.agent.iaaa.projects

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ProjectActionRaceTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun parallelUpdatesCannotReplaceVerifiedWithExecuted() {
        val file = File(temp.root, "projects.json")
        val store = ProjectStore(file)
        val p = store.create("Synthetic", "Fixture only")
        val pool = Executors.newFixedThreadPool(2)
        try {
            repeat(80) { n ->
                val a = store.addEntry(p.id, "action", "Fixture action $n")!!
                val start = CountDownLatch(1)
                val higher = pool.submit {
                    start.await()
                    ProjectStore(file).markAction(p.id, a.id, ProjectStore.ActionState.VERIFIED)
                }
                val lower = pool.submit {
                    start.await()
                    ProjectStore(file).markAction(p.id, a.id, ProjectStore.ActionState.EXECUTED)
                }
                start.countDown()
                higher.get(10, TimeUnit.SECONDS)
                lower.get(10, TimeUnit.SECONDS)
                val state = store.all().single().entries.first { it.id == a.id }.state
                assertEquals("parallel transition $n", ProjectStore.ActionState.VERIFIED, state)
            }
        } finally {
            pool.shutdownNow()
        }
    }
}
