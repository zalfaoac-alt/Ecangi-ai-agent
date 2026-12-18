package org.ecangi.agent.iaaa.composio

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ComposioAttachmentTransportTest {
    private val signed = "https://fixture.s3.amazonaws.com/object?X-Amz-Credential=fixture&X-Amz-Signature=fixture"

    @Test fun onlyHttpsSignedS3StorageLinksAreAllowed() {
        assertEquals("fixture.s3.amazonaws.com", ComposioAttachmentTransport.signedStorageUrl(signed).host)
        for (url in listOf("http://fixture.s3.amazonaws.com/object", "https://example.test/object",
            "https://fixture.s3.amazonaws.com.evil.test/object", "https://fixture.s3.amazonaws.com/object")) {
            assertThrows(GmailAttachmentFailure::class.java) { ComposioAttachmentTransport.signedStorageUrl(url) }
        }
    }

    @Test fun uploadUsesExactSnapshotAndNoProviderCredential() {
        val bytes = "approved content".toByteArray()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("PUT", request.method)
            assertNull(request.header("x-api-key"))
            assertNull(request.header("Authorization"))
            assertArrayEquals(bytes, Buffer().apply { request.body!!.writeTo(this) }.readByteArray())
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body("".toResponseBody()).build()
        }.build()
        val result = ComposioAttachmentTransport.stage(client, JSONObject().put("key", "fixture/object")
            .put("new_presigned_url", signed), GmailAttachmentFiles.Snapshot("note.txt", "note.txt", "text/plain",
                bytes))
        assertEquals(setOf("name", "mimetype", "s3key"), result.keys().asSequence().toSet())
        assertFalse(result.toString().contains("approved content"))
        assertFalse(result.toString().contains("X-Amz"))
    }

    @Test fun downloadChecksExactByteCountAndNeverAddsApiKey() {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            assertNull(chain.request().header("x-api-key"))
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body("abc".toResponseBody()).build()
        }.build()
        val result = JSONObject().put("file", JSONObject().put("name", "note.txt").put("s3url", signed))
        val part = GmailAttachmentRequest.Part("note.txt", "text/plain", 3, "private_fixture", null)
        assertArrayEquals("abc".toByteArray(), ComposioAttachmentTransport.download(client, result, part))
        assertThrows(GmailAttachmentFailure::class.java) {
            ComposioAttachmentTransport.download(client, result, GmailAttachmentRequest.Part("note.txt", "text/plain",
                4, "private_fixture", null))
        }
    }
}
