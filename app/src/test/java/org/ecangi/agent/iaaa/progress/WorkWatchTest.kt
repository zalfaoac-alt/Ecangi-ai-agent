package org.ecangi.agent.iaaa.progress

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkWatchTest {
    private class Watch : WorkWatch {
        val given = mutableListOf<WorkLog.Order>()
        override suspend fun orders() = given.toList()
    }

    @Test fun eachOrderIsTakenOnceAndStaysPartOfTheRequest() = runBlocking {
        val watch = Watch()
        val steering = Steering(watch)
        assertEquals("Q", steering.request("Q"))
        watch.given += WorkLog.Order(1, WorkLog.Wish.CHANGE, "only Beirut")
        assertEquals(listOf("only Beirut"), steering.look())
        assertTrue(steering.look().isEmpty())
        assertFalse(steering.finish)
        watch.given += WorkLog.Order(2, WorkLog.Wish.FINISH, "")
        assertTrue(steering.look().isEmpty())
        assertTrue(steering.finish)
        assertTrue(steering.request("Q").startsWith("Q\n") && "only Beirut" in steering.request("Q"))
    }
}
