package org.ecangi.agent.iaaa.deepmemory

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
}
