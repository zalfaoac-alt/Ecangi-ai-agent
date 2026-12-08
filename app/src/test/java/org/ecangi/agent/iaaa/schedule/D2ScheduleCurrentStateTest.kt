package org.ecangi.agent.iaaa.schedule

import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.KeyGenerator

class D2ScheduleCurrentStateTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun corruptPrimaryCannotMakeACancelledReminderRunnableFromAPreviousCopy() = withTestKey {
        val file = File(tmp.root, "schedules.json")
        val store = ScheduleStore(file)
        val e = store.add(false, "2050-01-02T07:00", "synthetic reminder")
        store.update(e.id) { it.copy(enabled = false) }
        assertFalse(checkNotNull(store.get(e.id, requireCurrent = true)).enabled)
        val damaged = file.readBytes().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        file.writeBytes(damaged)
        val prev = File(file.path + ".prev")
        val previous = prev.readBytes()
        val reopened = ScheduleStore(file)
        assertTrue(checkNotNull(reopened.get(e.id)).enabled) // previous data remains readable for recovery
        assertThrows(SecureJson.Damaged::class.java) { reopened.get(e.id, requireCurrent = true) }
        assertThrows(SecureJson.Damaged::class.java) { reopened.all(requireCurrent = true) }
        assertArrayEquals(damaged, file.readBytes())
        assertArrayEquals(previous, prev.readBytes())
    }

    @Test fun missingPrimaryWithAPreviousCopyCannotBecomeTheBasisOfANewWrite() = withTestKey {
        val file = File(tmp.root, "schedules.json")
        val store = ScheduleStore(file)
        val e = store.add(true, "07:00", "synthetic daily briefing")
        store.update(e.id) { it.copy(enabled = false) }
        assertTrue(file.delete())
        val prev = File(file.path + ".prev")
        val previous = prev.readBytes()
        val reopened = ScheduleStore(file)
        assertThrows(SecureJson.Damaged::class.java) { reopened.add(false, "2050-01-02T07:00", "another reminder") }
        assertThrows(SecureJson.Damaged::class.java) { reopened.update(e.id) { it.copy(enabled = true) } }
        assertFalse(file.exists())
        assertArrayEquals(previous, prev.readBytes())
    }

    @Test fun validPrimaryAndNewStoreKeepNormalSchedulingBehavior() = withTestKey {
        val file = File(tmp.root, "schedules.json")
        assertTrue(ScheduleStore(file).all(requireCurrent = true).isEmpty())
        val e = ScheduleStore(file).add(true, "07:00", "fixture")
        assertEquals(listOf(e), ScheduleStore(file).all(requireCurrent = true))
        val disabled = ScheduleStore(file).update(e.id) { it.copy(enabled = false) }
        assertEquals(disabled, ScheduleStore(file).get(e.id, requireCurrent = true))
        assertFalse(checkNotNull(disabled).enabled)
    }

    private fun withTestKey(block: () -> Unit) {
        val original = DeviceKey.override
        val key = KeyGenerator.getInstance("AES").apply { init(128) }.generateKey()
        DeviceKey.override = { key }
        try { block() } finally { DeviceKey.override = original }
    }
}
