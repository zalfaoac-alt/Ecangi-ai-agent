package org.ecangi.agent.iaaa.perf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate

class PaceLogTest {
    @get:Rule val tmp = TemporaryFolder()
    private val today = LocalDate.of(2026, 12, 26)
    private fun file() = File(tmp.root, "diag/pace.json")

    @Test fun `parts of one day are added and survive a restart`() {
        assertTrue(PaceLog(file()).add(today, PaceDay(cold = listOf(900))))
        assertTrue(PaceLog(file()).add(today, PaceDay(cold = listOf(1_100), frames = 5)))
        assertEquals(PaceDay(cold = listOf(900, 1_100), frames = 5), PaceLog(file()).days()[today])
    }

    @Test fun `days older than a month are let go`() {
        val log = PaceLog(file())
        log.add(today.minusDays(PaceLog.DAYS + 1), PaceDay(frames = 1))
        log.add(today.minusDays(PaceLog.DAYS), PaceDay(frames = 2))
        log.add(today, PaceDay(frames = 3))
        assertEquals(setOf(today.minusDays(PaceLog.DAYS), today), log.days().keys)
    }

    @Test fun `use is counted from the second reading on`() {
        val log = PaceLog(file())
        log.used(today, PhoneUse(cpuMs = 7_000, received = 100))
        assertEquals(PhoneUse(), log.days()[today]?.use ?: PhoneUse())
        PaceLog(file()).used(today, PhoneUse(cpuMs = 7_400, received = 40))
        assertEquals(PhoneUse(cpuMs = 400, received = 40), log.days()[today]!!.use)
    }

    @Test fun `a damaged record is kept aside and counting goes on`() {
        file().apply { parentFile!!.mkdirs(); writeText("{cut") }
        val log = PaceLog(file())
        assertTrue(log.days().isEmpty())
        assertTrue(log.add(today, PaceDay(frames = 3)))
        assertEquals(3, log.days()[today]!!.frames)
        assertTrue(file().parentFile!!.list()!!.any { it.startsWith("pace.json.damaged-") })
    }

    @Test fun `a write that fails is not reported as kept`() {
        File(tmp.root, "diag").writeText("a file where the folder should be")
        assertFalse(PaceLog(file()).add(today, PaceDay(frames = 3)))
        assertFalse(PaceLog(file()).used(today, PhoneUse(cpuMs = 1)))
    }

    @Test fun `the versions of one day are kept apart and summed for the day`() {
        PaceLog(file(), "v@a#1").add(today, PaceDay(frames = 3));
            PaceLog(file(), "v@b#2").add(today, PaceDay(frames = 4))
        PaceLog(file(), "v@b#2").used(today, PhoneUse(cpuMs = 5));
            PaceLog(file(), "v@b#2").used(today, PhoneUse(cpuMs = 7))
        assertEquals(listOf("v@a#1" to 3L, "v@b#2" to 4L), PaceLog(file()).samples().map { it.build to it.pace.frames })
        assertEquals(PaceDay(frames = 7, use = PhoneUse(cpuMs = 2)), PaceLog(file()).days()[today])
    }
}
