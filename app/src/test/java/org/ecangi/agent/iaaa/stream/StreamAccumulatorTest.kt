package org.ecangi.agent.iaaa.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class StreamAccumulatorTest {
    private fun choice(delta: String, finish: String) =
        """{"choices":[{"delta":$delta,"finish_reason":$finish}]}"""

    private fun failure(acc: StreamAccumulator): String = try {
        acc.turn()
        fail("this stream must not become a reply")
        ""
    } catch (e: IOException) {
        e.message.orEmpty()
    }

    private fun feed(raw: String): StreamAccumulator = StreamAccumulator().also { acc ->
        raw.lines().filter { it.startsWith("data:") }.map { it.removePrefix("data:").trim() }.forEach { acc.accept(it) }
    }

    @Test fun textPiecesJoinIntoOneTurn() {
        val turn = feed(StreamFixtures.answerStream("Hel", "lo")).turn()
        assertEquals("Hello", turn.content)
        assertEquals("stop", turn.finishReason)
        assertTrue(turn.toolCalls.isEmpty())
        assertNull(turn.reasoningContent)
    }

    @Test fun acceptReportsWhetherTheVisibleTextGrew() {
        val acc = StreamAccumulator()
        assertTrue(acc.accept(StreamFixtures.text("a").removePrefix("data:").trim()))
        assertTrue(!acc.accept("[DONE]"))
        assertTrue(acc.finished)
        assertTrue(!acc.accept("{\"choices\":[]}"))
    }

    @Test fun reasoningIsKeptApartFromTheAnswer() {
        val acc = StreamAccumulator()
        acc.accept(choice("""{"reasoning_content":"think"}""", "null"))
        acc.accept(choice("""{"content":"ok"}""", "\"stop\""))
        val turn = acc.turn()
        assertEquals("ok", turn.content)
        assertEquals("think", turn.reasoningContent)
    }

    @Test fun toolCallArgumentsAreAssembledAcrossPieces() {
        val turn = feed(StreamFixtures.toolCallStream()).turn()
        assertNull(turn.content)
        assertEquals(1, turn.toolCalls.size)
        assertEquals("call_1", turn.toolCalls[0].id)
        assertEquals("open_app", turn.toolCalls[0].name)
        assertEquals("{\"a\":1}", turn.toolCalls[0].arguments)
    }

    @Test fun aCutOffToolCallIsNeverReturnedForExecution() {
        val acc = StreamAccumulator()
        val function = """{"name":"n","arguments":"{"}"""
        val call = """{"tool_calls":[{"index":0,"id":"c","function":$function}]}"""
        acc.accept(choice(call, "\"length\""))
        assertTrue(acc.turn().toolCalls.isEmpty())
    }

    @Test fun aToolWithoutAValidFinishAndACompleteJsonArgumentIsNotExecutable() {
        val acc = StreamAccumulator()
        val partial = """{"tool_calls":[{"index":0,"id":"c","function":{"name":"read","arguments":"{"}}]}"""
        acc.accept(choice(partial, "null"))
        acc.accept("[DONE]")
        assertTrue(failure(acc).isNotEmpty())
    }

    @Test fun aStreamThatStoppedEarlyIsAnIoFailure() {
        val acc = StreamAccumulator()
        acc.accept(StreamFixtures.text("a").removePrefix("data:").trim())
        assertTrue(failure(acc).contains("end marker"))
    }

    @Test fun aToolCallWithoutIdOrNameIsRejected() {
        val acc = StreamAccumulator()
        val function = """{"arguments":"{}"}"""
        val call = """{"tool_calls":[{"index":0,"function":$function}]}"""
        acc.accept(choice(call, "\"tool_calls\""))
        assertTrue(failure(acc).contains("Malformed"))
    }
    private fun rejectsPiece(acc: StreamAccumulator, delta: String) {
        try {
            acc.accept(choice(delta, "null"))
            fail("Malformed tool delta must not be accepted")
        } catch (e: IOException) {
            assertTrue(e.message.orEmpty().isNotBlank())
        }
    }

    @Test fun sameStreamedToolIdCannotChangeItsFunctionName() {
        val acc = StreamAccumulator()
        acc.accept(choice("""{"tool_calls":[{"index":0,"id":"c","function":{"name":"read","arguments":"{}"}}]}""", "null"))
        rejectsPiece(acc, """{"tool_calls":[{"index":0,"id":"c","function":{"name":"delete"}}]}""")
    }

    @Test fun nonStringStreamedFunctionNameIsRejected() {
        val acc = StreamAccumulator()
        rejectsPiece(acc, """{"tool_calls":[{"index":0,"id":"c","function":{"name":7,"arguments":"{}"}}]}""")
    }

    @Test fun nonStringStreamedArgumentsAreRejectedInsteadOfCoercedIntoJson() {
        val acc = StreamAccumulator()
        rejectsPiece(acc, """{"tool_calls":[{"index":0,"id":"c","function":{"name":"read","arguments":{"file":"synthetic"}}}]}""")
    }

    @Test fun repeatedIdenticalNameAndStringArgumentPiecesRemainValid() {
        val acc = StreamAccumulator()
        acc.accept(choice("""{"tool_calls":[{"index":0,"id":"c","function":{"name":"read","arguments":"{"}}]}""", "null"))
        acc.accept(choice("""{"tool_calls":[{"index":0,"id":"c","function":{"name":"read","arguments":"}"}}]}""", "null"))
        acc.accept(choice("{}", "\"tool_calls\""))
        val call = acc.turn().toolCalls.single()
        assertEquals("c", call.id)
        assertEquals("read", call.name)
        assertEquals("{}", call.arguments)
    }
    @Test fun malformedChoicesCannotBeIgnoredAfterAnEarlierValidCall() {
        val acc = StreamAccumulator()
        acc.accept(choice("""{"tool_calls":[{"index":0,"id":"c","function":{"name":"read","arguments":"{}"}}]}""", "null"))
        val error = runCatching { acc.accept("""{"choices":{"delta":{}}}""") }.exceptionOrNull()
        assertTrue(error is IOException)
    }

    @Test fun explicitRefusalAndProviderErrorRetainPriorityOverMalformedFields() {
        val refusal = runCatching { StreamAccumulator().accept(choice("""{"tool_calls":5}""", "\"content_filter\"")) }.exceptionOrNull()
        assertTrue(refusal is org.ecangi.agent.iaaa.provider.CompatibleRefusal)
        val error = runCatching { StreamAccumulator().accept(choice("""{"tool_calls":5}""", "\"error\"")) }.exceptionOrNull()
        assertTrue(error is org.ecangi.agent.iaaa.provider.CompatibleHttpError)
    }
}
