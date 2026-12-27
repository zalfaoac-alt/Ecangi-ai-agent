package org.ecangi.agent.iaaa.cite

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** C5 final closure (C): the owner gives each turn its own id, visible in the context, and ends it in all cases. */
class AssessmentTurnsTest {
    @Test fun eachTurnHasItsOwnIdVisibleInsideAndEndedAfter() = runBlocking {
        SemanticSupport.clear()
        val ids = (1..3).map {
            AssessmentTurns.owned { turn ->
                assertEquals(turn, SemanticSupport.TURN.get())
                withContext(kotlinx.coroutines.Dispatchers.IO) {
                    assertEquals("kept across a thread switch", turn, SemanticSupport.TURN.get()) }
                SemanticSupport.remember("$turn:x", "a b", emptyList(), SemanticSupport.Verdict.FACT)
                assertEquals(SemanticSupport.Verdict.FACT, SemanticSupport.verdict("$turn:x", "a b", emptyList()))
                turn
            }
        }
        assertEquals(3, ids.toSet().size)
        ids.forEach { assertNull(SemanticSupport.verdict("$it:x", "a b", emptyList())) }
        assertEquals(0, SemanticSupport.liveScopes())
    }

    @Test fun anIdIsNeverReused() = assertNotEquals(AssessmentTurns.newId(), AssessmentTurns.newId())
}
