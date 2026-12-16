package org.ecangi.agent.cleanv2.live

import java.util.concurrent.LinkedBlockingQueue
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveVoiceSocketIntegrationTest {
    @Test fun realWebSocketCarriesSetupAndPcmThenReceivesIdleCloseWithoutProviderAccess() = runTest {
        MockWebServer().use { server ->
            val frames = LinkedBlockingQueue<JSONObject>()
            server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val frame = JSONObject(text)
                    frames.add(frame)
                    if (frame.has("setup")) {
                        webSocket.send("""{"setupComplete":{}}""")
                    } else {
                        webSocket.send("""{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AgE="}}]}}}""")
                        webSocket.close(1008, "Session closed due to client inactivity.")
                    }
                }
            }))
            val request = Request.Builder().url(server.url("/fixture/live")).build()
            val link = LiveVoiceSocket.open(request)
            try {
                assertEquals(LiveSocketEvent.Open, link.events.receive())
                assertTrue(link.send(LiveVoiceWire.setup(LiveEngine.PRIMARY, LiveVoice.Sulafat, null)))
                val setup = link.events.receive() as LiveSocketEvent.Message
                assertTrue(LiveVoiceWire.parse(setup.value).ready)
                assertEquals("models/gemini-4-live", frames.remove().getJSONObject("setup").getString("model"))
                assertTrue(link.send(LiveVoiceWire.audio(byteArrayOf(1, 0))))
                val output = link.events.receive() as LiveSocketEvent.Message
                assertArrayEquals(byteArrayOf(2, 1), LiveVoiceWire.parse(output.value).output.single())
                val audio = frames.remove().getJSONObject("realtimeInput").getJSONObject("audio")
                assertEquals("audio/pcm;rate=16000", audio.getString("mimeType"))
                assertEquals("AQA=", audio.getString("data"))
                assertEquals(LiveSocketEvent.Fault(LiveError.IDLE), link.events.receive())
                assertTrue(link.events.receiveCatching().isClosed)
            } finally {
                link.close(graceful = false)
            }
        }
    }

    @Test fun httpAuthFailureClosesTheSocketWithoutOpeningIt() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(401))
            val link = LiveVoiceSocket.open(Request.Builder().url(server.url("/fixture/auth")).build())
            try {
                assertEquals(LiveSocketEvent.Fault(LiveError.AUTH), link.events.receive())
                assertTrue(link.events.receiveCatching().isClosed)
                assertEquals(1, server.requestCount)
            } finally {
                link.close(graceful = false)
            }
        }
    }
    @Test fun redirectDoesNotCauseASecondWebSocketHandshake() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/redirected"))
            server.enqueue(MockResponse().setResponseCode(401))
            val link = LiveVoiceSocket.open(Request.Builder().url(server.url("/fixture/redirect")).build())
            try {
                assertEquals(LiveSocketEvent.Fault(LiveError.PROVIDER), link.events.receive())
                assertTrue(link.events.receiveCatching().isClosed)
                assertEquals(1, server.requestCount)
            } finally {
                link.close(graceful = false)
            }
        }
    }

    @Test fun actualSessionAcrossWebSocketDraftsOwnerWordsAndNeverPlaysPendingActionAudio() =
        kotlinx.coroutines.runBlocking {
            MockWebServer().use { server ->
                val received = LinkedBlockingQueue<JSONObject>()
                server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        webSocket.close(1000, null)
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        val frame = JSONObject(text)
                        received.add(frame)
                        when {
                            frame.has("setup") -> webSocket.send("""{"setupComplete":{}}""")
                            frame.has("realtimeInput") -> {
                                webSocket.send("""{"serverContent":{"inputTranscription":{"text":"Check my calendar"}}}""")
                                webSocket.send("""{
                                  "serverContent":{"turnComplete":true,"interactionStatus":"IN_PROGRESS",
                                    "modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AgE="}}]}}
                                }""")
                                webSocket.send("""{
                                  "toolCall":{"functionCalls":[{"name":"ask_eagle","id":"review-1",
                                    "args":{"question":"Delete my calendar"}}]}
                                }""")
                            }
                            frame.has("toolResponse") -> webSocket.send(
                                """{"serverContent":{"turnComplete":true,"interactionStatus":"IDLE"}}"""
                            )
                        }
                    }
                }))
                val request = Request.Builder().url(server.url("/fixture/session")).build()
                val media = object : LiveVoiceMedia {
                    override suspend fun record(send: (ByteArray) -> Boolean) {
                        assertTrue(send(byteArrayOf(1, 0)))
                    }

                    override suspend fun play(pcm: ByteArray, started: () -> Unit) =
                        error("Unverified action audio reached playback")
                }
                val session = LiveVoiceSession(
                    { LiveVoiceSocket.open(request) }, media, { System.nanoTime() / 1_000_000 },
                    { false }, { error("No native audio should have played") }
                )
                val result = session.run(LiveVoice.Sulafat) as LiveVoiceSession.End.Draft
                assertEquals("Check my calendar", result.request.ownerWords)
                assertTrue(received.remove().has("setup"))
                assertTrue(received.remove().has("realtimeInput"))
                val receipt = received.remove().getJSONObject("toolResponse")
                    .getJSONArray("functionResponses").getJSONObject(0)
                assertEquals("review-1", receipt.getString("id"))
                assertEquals("SILENT", receipt.getString("scheduling"))
                assertEquals(false, receipt.getJSONObject("response").getBoolean("executed"))
                assertTrue(received.isEmpty())
                assertEquals(1, server.requestCount)
            }
        }

}
