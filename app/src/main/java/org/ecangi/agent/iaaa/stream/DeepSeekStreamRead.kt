package org.ecangi.agent.iaaa.stream

import okhttp3.Response
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.composio.PromiseGmailRun
import org.ecangi.agent.iaaa.promises.PromiseMailRead
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import org.ecangi.agent.iaaa.selfcheck.TraceRuntime
import org.json.JSONObject
import java.io.IOException
import kotlin.coroutines.CoroutineContext

/** Live reading of a DeepSeek chat stream ([streamFor] also serves the other services): the text goes to the screen while it arrives. */
internal object DeepSeekStreamRead {
    /** Only the owner's own answer round streams; audits, traces, promise runs and mail reads stay whole-reply. */
    fun streamFor(context: CoroutineContext): ReplyStream? {
        val blocked = context[SelfCheckBoundary.Key] != null || context[PromiseGmailRun] != null ||
            context[PromiseMailRead.Key] != null || context[TraceRuntime] != null
        return if (blocked) null else ReplyStream.activeIn(context)
    }

    fun decorate(body: JSONObject): JSONObject =
        body.put("stream", true).put("stream_options", JSONObject().put("include_usage", true))

    fun read(response: Response, stream: ReplyStream): ModelTurn {
        val source = (response.body ?: throw IOException("Empty HTTP body")).source()
        val accumulator = StreamAccumulator()
        stream.reset()
        generateSequence { source.readUtf8Line() }
            .mapNotNull { line -> line.takeIf { it.startsWith("data:") }?.removePrefix("data:")?.trim() }
            .filter { it.isNotEmpty() }
            .takeWhile { take(it, accumulator, stream) }
            .count()
        val turn = accumulator.turn()
        org.ecangi.agent.iaaa.provider.badEnding(turn.finishReason, null)?.let { stream.withdraw(); throw it }
        // A round that ends in tool calls is not the answer; its draft is withdrawn.
        if (turn.toolCalls.isEmpty()) stream.flush(accumulator.content.toString()) else stream.withdraw()
        return turn
    }

    /** Feeds one payload; false at the end marker, which stops the reading. */
    private fun take(data: String, accumulator: StreamAccumulator, stream: ReplyStream): Boolean {
        if (accumulator.accept(data)) stream.offer(accumulator.content.toString())
        return data != "[DONE]"
    }
}
