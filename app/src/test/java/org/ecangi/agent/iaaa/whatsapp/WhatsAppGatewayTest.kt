package org.ecangi.agent.iaaa.whatsapp

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class WhatsAppGatewayTest {
    @Test fun searchUsesTheEnteredHostAndAuthorizationHeader() = runTest {
        val appToken = "synthetic-whatsapp-read-token-1234"
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("https://owner.example/eagle/whatsapp/search", request.url.toString())
            assertEquals("Bearer $appToken", request.header("Authorization"))
            val body = Buffer().also { request.body?.writeTo(it) }.readUtf8()
            assertEquals("fixture", JSONObject(body).getString("query"))
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"status":"ok"}""".toResponseBody()).build()
        }.build()
        val reply = WhatsAppGateway(client).post("https://owner.example", "search", appToken,
            JSONObject().put("query", "fixture"))
        assertEquals("ok", reply.getString("status"))
    }
}
