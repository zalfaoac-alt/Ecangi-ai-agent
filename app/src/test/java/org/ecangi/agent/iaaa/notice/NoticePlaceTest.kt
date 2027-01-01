package org.ecangi.agent.iaaa.notice

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NoticePlaceTest {
    @After fun clear() { NoticeOpen.taken(); NoticeOpen.showBackground(false) }

    @Test fun aTapLeadsToTheThingItselfAndNothingUnknownIsOpened() {
        assertEquals(NoticeOpen.Target(NoticePlace.TASK, "t1"), NoticeOpen.read("TASK", "t1"))
        assertEquals(NoticeOpen.Target(NoticePlace.PROMISES, ""), NoticeOpen.read("PROMISES", null))
        assertNull(NoticeOpen.read(null, "t1"))
        assertNull(NoticeOpen.read("SETTINGS", "t1"))
        assertNull("the chat is open already", NoticeOpen.read("CHAT", ""))
        assertNull("its own guarded door", NoticeOpen.read("PREDICTIVE", ""))
        assertEquals(80, NoticeOpen.read("REMINDER", "x".repeat(500))?.about?.length)
    }

    @Test fun theTargetWaitsUntilItIsTaken() {
        val target = NoticeOpen.Target(NoticePlace.REMINDER, "r1")
        NoticeOpen.ask(target)
        assertEquals(target, NoticeOpen.target.value)
        NoticeOpen.taken()
        assertNull(NoticeOpen.target.value)
        NoticeOpen.ask(target)
        assertNull(NoticeOpen.accept(null))
        assertNull("opened without a notice, the old tap is over", NoticeOpen.target.value)
        NoticeOpen.showBackground(true)
        assertEquals(true, NoticeOpen.background.value)
    }
}
