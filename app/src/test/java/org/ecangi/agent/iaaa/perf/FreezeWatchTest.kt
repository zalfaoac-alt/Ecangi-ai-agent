package org.ecangi.agent.iaaa.perf

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** A real thread stands in for the screen's thread. */
class FreezeWatchTest {
    private val screen = Executors.newSingleThreadExecutor { r -> Thread(r, "screen") }
    private val found = mutableListOf<Freeze>()
    @Volatile private var place = listOf("nothing")
    private val watch = FreezeWatch({ answer -> screen.execute(answer) }, { place }, { found += it }, limit = 200)

    @After fun close() { screen.shutdownNow() }

    @Test fun `a screen that answers is no freeze`() {
        repeat(20) { watch.round() }
        assertTrue(found.isEmpty())
    }

    @Test fun `a blocked screen is measured and its place is written while it is blocked`() {
        place = listOf("ChatStore.readAll:40")
        screen.execute { Thread.sleep(500); place = listOf("too late") }
        watch.round()
        val freeze = found.single()
        assertEquals(listOf("ChatStore.readAll:40"), freeze.where)
        assertTrue("${freeze.ms} ms", freeze.ms in 400..3_000)
    }

    @Test fun `closing the window ends the question without calling it a freeze`() {
        val open = AtomicBoolean(true)
        val hold = Object()
        screen.execute { synchronized(hold) { runCatching { hold.wait(10_000) } } }
        val asking = thread { watch.round { open.get() } }
        Thread.sleep(300)
        open.set(false)
        asking.join(2_000)
        assertTrue("the watcher must not stay behind", !asking.isAlive)
        assertTrue(found.isEmpty())
    }
}
