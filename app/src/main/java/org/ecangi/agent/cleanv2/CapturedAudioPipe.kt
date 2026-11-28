package org.ecangi.agent.cleanv2

import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import java.util.concurrent.atomic.AtomicBoolean

/** EOF is published only after the clip is written. A recognizer result needs evidence the pipe was drained. */
internal class CapturedAudioPipe private constructor(
    val read: ParcelFileDescriptor,
    private val write: ParcelFileDescriptor
) : AutoCloseable {
    companion object {
        fun open(): CapturedAudioPipe {
            val fds = ParcelFileDescriptor.createPipe()
            return CapturedAudioPipe(fds[0], fds[1])
        }

        fun consumed(allWritten: Boolean, hasUnreadBytes: Boolean, eof: Boolean) =
            allWritten && !hasUnreadBytes && eof
    }

    private val written = AtomicBoolean()
    private val closed = AtomicBoolean()

    fun write(pcm: ByteArray) {
        val fd = write.fileDescriptor
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                Os.fcntlInt(fd, OsConstants.F_SETFL, OsConstants.O_NONBLOCK)
            } else error("Nonblocking recorded audio needs Android API 30")
            val ready = StructPollfd().apply { this.fd = fd; events = OsConstants.POLLOUT.toShort() }
            var sent = 0
            while (!closed.get() && sent < pcm.size) {
                try {
                    sent += Os.write(fd, pcm, sent, pcm.size - sent)
                } catch (e: ErrnoException) {
                    if (e.errno != OsConstants.EAGAIN) throw e
                    Os.poll(arrayOf(ready), 100)
                }
            }
            written.set(sent == pcm.size)
        } finally {
            runCatching { write.close() }
        }
    }

    fun drained(): Boolean = runCatching {
        val descriptor = StructPollfd().apply { fd = read.fileDescriptor; events = OsConstants.POLLIN.toShort() }
        Os.poll(arrayOf(descriptor), 0)
        val flags = descriptor.revents.toInt()
        consumed(written.get(), (flags and OsConstants.POLLIN) != 0, (flags and OsConstants.POLLHUP) != 0)
    }.getOrDefault(false)

    override fun close() {
        closed.set(true)
        runCatching { read.close() }
        runCatching { write.close() }
    }
}
