package org.ecangi.agent.iaaa.notice

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class NoticeCareTest {
    @Test fun everyChangeIsHeard() = runBlocking {
        val before = NoticeCare.revision.first()
        NoticeCare.changed(); NoticeCare.changed()
        assertEquals(before + 2, NoticeCare.revision.first())
    }
}
