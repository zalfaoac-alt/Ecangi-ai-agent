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

    /** STR-07, STR-13: a retry that breaks sooner than the first try does not lose what the first one wrote. */
    @Test fun theLongestUnfinishedTextSurvivesARetry() {
        stream.offer("The first try wrote this much")
        stream.reset()
        assertEquals("The first try wrote this much", stream.unfinished())
        stream.offer("The sec")
        assertEquals("The first try wrote this much", stream.unfinished())
        stream.offer("The second try wrote even more than that")
        assertEquals("The second try wrote even more than that", stream.unfinished())
    }

    @Test fun wordsInsideTheGapAreNotLostWhenTheConnectionBreaks() {
        stream.offer("a")
        stream.offer("a few more words")
        assertEquals(listOf("a"), seen)
        assertEquals("a few more words", stream.unfinished())
    }

    @Test fun aWithdrawnDraftIsNotAnUnfinishedAnswer() {
        stream.offer("I will look that up")
        stream.withdraw()
        assertEquals("", seen.last())
        assertEquals("", stream.unfinished())
    }

    /** STR-09: what arrives after Stop never reaches the screen. */
    @Test fun lateTextAfterTheEndIsDropped() {
        stream.offer("kept")
        stream.close()
        now += ReplyStream.MIN_GAP_MILLIS
        stream.offer("kept and late")
        stream.flush("kept and late")
        stream.reset()
        stream.withdraw()
        assertEquals(listOf("kept"), seen)
        assertEquals("kept", stream.unfinished())
    }
}
