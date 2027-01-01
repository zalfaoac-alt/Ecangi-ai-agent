package org.ecangi.agent.iaaa.spend

import okhttp3.MediaType
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lets a streamed reply pass to the reader untouched while remembering its last bytes, where the provider puts the
 * usage block. [onEnd] runs once, when the stream ends or is closed, with the last "data:" line that carried usage
 * (null when none did, which the meter records as unavailable, never as zero).
 */
internal class StreamUsageTap(
    private val upstream: ResponseBody,
    private val onEnd: (String?) -> Unit
) : ResponseBody() {
    companion object {
        const val TAIL_BYTES = 8_192L

        fun isStream(response: Response): Boolean =
            response.header("Content-Type").orEmpty().contains("text/event-stream", ignoreCase = true) ||
                response.body?.contentType()?.subtype.equals("event-stream", ignoreCase = true)

        /** Pure: the last usage-carrying data payload in [tail]. */
        fun usageLine(tail: String): String? = tail.lineSequence()
            .lastOrNull { it.startsWith("data:") && it.contains("\"usage\":{") }
            ?.removePrefix("data:")?.trim()
    }

    private val tail = Buffer()
    private val ended = AtomicBoolean(false)

    private fun end() {
        if (!ended.compareAndSet(false, true)) return
        onEnd(synchronized(tail) { usageLine(tail.snapshot().utf8()) })
    }

    private val tapped: BufferedSource by lazy {
        object : ForwardingSource(upstream.source()) {
            override fun read(sink: Buffer, byteCount: Long): Long {
                val read = super.read(sink, byteCount)
                if (read < 0) end() else keep(sink, read)
                return read
            }

            override fun close() {
                end()
                super.close()
            }
        }.buffer()
    }

    private fun keep(sink: Buffer, read: Long) {
        synchronized(tail) {
            sink.copyTo(tail, sink.size - read, read)
            if (tail.size > TAIL_BYTES) tail.skip(tail.size - TAIL_BYTES)
        }
    }

    override fun contentType(): MediaType? = upstream.contentType()
    override fun contentLength(): Long = -1L
    override fun source(): BufferedSource = tapped
}
