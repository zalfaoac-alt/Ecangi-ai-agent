package org.ecangi.agent.iaaa.learning

import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.KeyWrap
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate

class ExperienceInboxTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = KeyWrap.newKey()
    private fun file() = File(tmp.root, ExperienceInbox.FILE_NAME)
    private val one = Observation(LocalDate.of(2026, 12, 23), DayPart.EVENING, mapOf("dial" to Outcome.DECLINED))

    @Before fun sealed() { DeviceKey.override = { key } }
    @After fun reset() { DeviceKey.override = null }

    @Test fun whatWaitsSurvivesARestartSealedAndLeavesOnlyWhenCounted() {
        val two = one.copy(id = "two")
        ExperienceInbox(file()).apply { add(one); add(two); add(one) }
        assertEquals(listOf(one, two), ExperienceInbox(file()).load())
        assertTrue(MemoryCrypto.isSealed(file().readBytes()))
        ExperienceInbox(file()).remove(setOf(one.id))
        assertEquals(listOf(two), ExperienceInbox(file()).load())
    }
}
