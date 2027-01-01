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
    private const val MAX_LINE = 512L * 1024
    private const val MAX_TOTAL = 8L * 1024 * 1024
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
        val event = StringBuilder()
        var total = 0L
        try {
            while (!source.exhausted()) {
                val line = source.readUtf8LineStrict(MAX_LINE)
                total += line.toByteArray(Charsets.UTF_8).size + 1L
                if (total > MAX_TOTAL) throw IOException("Model stream exceeds the size limit")
                if (line.startsWith("data:")) {
                    if (event.isNotEmpty()) event.append('\n')
                    event.append(line.removePrefix("data:").removePrefix(" "))
                } else if (line.isEmpty() && event.isNotEmpty()) {
                    val payload = event.toString()
                    event.clear()
                    if (!take(payload, accumulator, stream)) break
                }
            }
            if (event.isNotEmpty()) throw IOException("Model stream ended before its event delimiter")
        } catch (refused: org.ecangi.agent.iaaa.provider.CompatibleRefusal) {
            stream.withdraw()
            throw refused
        }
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
