package org.ecangi.agent.iaaa.stream

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ReplyStreamTest {
    private var now = 1_000L
    private val seen = mutableListOf<String>()
    private val stream = ReplyStream({ seen += it }, { now })

    @Test fun textInsideTheGapIsHeldAndFlushedAtTheEnd() {
        stream.offer("a")
        now += 10
        stream.offer("ab")
        assertEquals(listOf("a"), seen)
        stream.flush("ab")
        assertEquals(listOf("a", "ab"), seen)
    }

    @Test fun textAfterTheGapIsSentAndUnchangedTextIsNot() {
        stream.offer("a")
        now += ReplyStream.MIN_GAP_MILLIS
        stream.offer("a")
        assertEquals(listOf("a"), seen)
        stream.offer("ab")
        stream.offer("abc")
        assertEquals(listOf("a", "ab"), seen)
    }

    @Test fun resetWithdrawsTheDraft() {
        stream.offer("a")
        stream.reset()
        assertEquals(listOf("a", ""), seen)
    }

    @Test fun onlyAnAnswerRoundMayStream() = runBlocking {
        assertNull(ReplyStream.activeIn(kotlin.coroutines.coroutineContext))
        withContext(stream) {
            assertNull(ReplyStream.activeIn(kotlin.coroutines.coroutineContext))
            ReplyStream.round { assertNotNull(ReplyStream.activeIn(kotlin.coroutines.coroutineContext)) }
        }
        ReplyStream.round { assertNull(ReplyStream.activeIn(kotlin.coroutines.coroutineContext)) }
    }
}
