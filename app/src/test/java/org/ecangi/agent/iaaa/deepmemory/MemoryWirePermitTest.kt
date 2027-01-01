package org.ecangi.agent.iaaa.deepmemory

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okio.Buffer
import okio.BufferedSink
import org.ecangi.agent.iaaa.ProviderFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryWirePermitTest {
    @Test fun permitPreservesBodyContractButRefusesAtWriteAfterRevocation() {
        var current = true
        val permit = MemoryWirePermit {
            if (!current) throw ProviderFailure.Unavailable(MemorySwitch.REVOKED)
        }
        val body = object : RequestBody() {
            override fun contentType() = "application/json".toMediaType()
            override fun contentLength() = 2L
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) { sink.writeUtf8("{}") }
        }
        val original = Request.Builder().url("https://example.invalid/").post(body).build()
        val wrapped = checkNotNull(permit.guard(original).body)
        assertEquals(body.contentType(), wrapped.contentType())
        assertEquals(body.contentLength(), wrapped.contentLength())
        assertTrue(wrapped.isOneShot())
        assertEquals(body.isDuplex(), wrapped.isDuplex())
        val positive = Buffer()
        wrapped.writeTo(positive)
        assertEquals("{}", positive.readUtf8())
        current = false
        val denied = Buffer()
        assertTrue(runCatching { wrapped.writeTo(denied) }.exceptionOrNull() is ProviderFailure.Unavailable)
        assertEquals(0L, denied.size)
        assertTrue(runCatching { permit.guard(original) }.exceptionOrNull() is ProviderFailure.Unavailable)
    }
}
