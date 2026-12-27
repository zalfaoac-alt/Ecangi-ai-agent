package org.ecangi.agent.iaaa.deepmemory

import kotlinx.coroutines.async
import org.junit.Assert.assertEquals
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MemorySwitchTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var phone: FakePhone

    @Before fun start() { phone = FakePhone(folder.root); phone.start() }
    @After fun stop() = FakePhone.stop()

    @Test fun memoryIsOnUntilHeSwitchesItOffAndTheChoiceStays() {
        assertFalse(MemorySwitch.off(phone))
        MemorySwitch.set(phone, off = true)
        assertTrue(MemorySwitch.off(phone))
        MemorySwitch.set(phone, off = false)
        assertFalse(MemorySwitch.off(phone))
    }

    @Test fun offTakesAwaySavingAndReadingButNotForgetting() {
        listOf("remember", "recall", "connect_dots", "learn_lesson").forEach {
            assertFalse(it, MemorySwitch.permits(true, it)); assertTrue(it, MemorySwitch.permits(false, it))
        }
        listOf("forget", "web_search", "create_document").forEach { assertTrue(it, MemorySwitch.permits(true, it)) }
        assertTrue(MemorySwitch.NOTE.contains("switched off"))
    }

    /** MEM-16: he switches memory off while the model is still answering; nothing of it is kept, and nothing new is
     * asked. */
    @Test fun workThatWasUnderWayKeepsNothingOnceItIsOff() = kotlinx.coroutines.runBlocking {
        var on = true
        val reply = kotlinx.coroutines.CompletableDeferred<String>()
        val work = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            MemorySwitch.whileOn({ on }) { reply.await() } }
        on = false
        reply.complete("Lives in Paris")
        assertEquals(null, work.await())
        assertEquals(null, MemorySwitch.whileOn({ on }) { error("must not ask") })
        on = true
        assertEquals("x", MemorySwitch.whileOn({ on }) { "x" })
    }
}
