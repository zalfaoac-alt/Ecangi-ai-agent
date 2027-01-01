package org.ecangi.agent.iaaa.deepmemory

import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * The authority of a model projection travels to the transport, even through internal provider retries.
 * Once a body begins under a live permit it may already be on the wire; no subsequent body starts after revocation.
 */
internal class MemoryWirePermit(private val verify: () -> Unit) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<MemoryWirePermit>

    fun require() = verify()

    /** Recheck before queueing and again at the actual body write (including each OkHttp retry). */
    fun guard(request: Request): Request {
        require()
        val payload = request.body ?: return request
        val guarded = object : RequestBody() {
            override fun contentType() = payload.contentType()
            override fun contentLength() = payload.contentLength()
            override fun isOneShot() = payload.isOneShot()
            override fun isDuplex() = payload.isDuplex()
            override fun writeTo(sink: BufferedSink) { require(); payload.writeTo(sink) }
        }
        return request.newBuilder().method(request.method, guarded).build()
    }
}
