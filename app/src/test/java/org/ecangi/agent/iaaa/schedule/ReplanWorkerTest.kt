package org.ecangi.agent.iaaa.schedule

import java.io.File
import org.ecangi.agent.iaaa.schedule.ReplanWorker.Companion.Next
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A daily task whose next alarm could not be set is not lost until he opens Eagle again. */
class ReplanWorkerTest {
    @Test fun itStopsWhenEveryAlarmIsSetAndNeverTriesWithoutEnd() {
        assertEquals(Next.DONE, ReplanWorker.next(0, 0))
        assertEquals(Next.AGAIN, ReplanWorker.next(2, 0))
        assertEquals("a store that cannot be read is no empty schedule", Next.AGAIN, ReplanWorker.next(null, 0))
        assertEquals(Next.AGAIN, ReplanWorker.next(1, 6))
        assertEquals(Next.GIVE_UP, ReplanWorker.next(1, 7))
        assertEquals(Next.DONE, ReplanWorker.next(0, 7))
    }

    /** Every place that sets the next alarm and only notes a failure asks for the later try too. */
    @Test fun noFailureToPlanIsOnlyWrittenInTheLog() {
        val source = File("src/main/java/org/ecangi/agent/iaaa/schedule/ScheduledWorker.kt").readText()
        val noted = Regex("trace\\(e\\.id, \"replan_failed\", it\\.javaClass\\.simpleName\\)(.*)").findAll(source)
            .toList()
        assertEquals(2, noted.size)
        noted.forEach { assertTrue(it.value, it.groupValues[1].contains("ReplanWorker.later")) }
        assertTrue(source.contains("if (it.getOrDefault(1) > 0) ReplanWorker.later(context)"))
        assertFalse("a failed read must not end quietly", source.contains("runCatching { s.get(e.id) }.getOrNull()"))
    }
}
