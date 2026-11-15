package org.ecangi.agent

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SmartRouterResilienceTest {
    private val validFinal = """{"type":"final","answer":"Completed"}"""

    private class FakeTransport(
        private val response: String? = null,
        private val failure: Exception? = null
    ) : ChatTransport {
        var calls = 0
        var receivedKey: String? = null
        override fun ask(key: String, turns: JSONArray): String {
            calls++
            receivedKey = key
            failure?.let { throw it }
            return requireNotNull(response)
        }
    }

    private fun turns(text: String) = JSONArray().put(
        JSONObject().put("role", "user").put("content", text)
    )

    private fun router(
        providers: List<Pair<String, ChatTransport>>,
        enabled: (String) -> Boolean = { true },
        credentials: (String) -> String = { "test-key" }
    ): SmartRouter {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return SmartRouter(
            context = context,
            providers = providers,
            credentialProvider = credentials,
            providerEnabled = enabled,
            enforceCredentialFormat = false
        )
    }

    @Test fun firstHealthyProviderIsSelected() {
        val groq = FakeTransport(response = validFinal)
        val deepseek = FakeTransport(response = validFinal)
        val subject = router(listOf("groq" to groq, "deepseek" to deepseek))
        assertEquals(validFinal, subject.ask("", turns("Hello")))
        assertEquals("groq", subject.lastUsedProvider)
        assertEquals(1, groq.calls)
        assertEquals(0, deepseek.calls)
    }

    @Test fun disabledProviderIsNeverCalled() {
        val groq = FakeTransport(response = validFinal)
        val deepseek = FakeTransport(response = validFinal)
        val subject = router(
            listOf("groq" to groq, "deepseek" to deepseek),
            enabled = { it != "groq" }
        )
        assertEquals(validFinal, subject.ask("", turns("Hello")))
        assertEquals(0, groq.calls)
        assertEquals(1, deepseek.calls)
        assertEquals("deepseek", subject.lastUsedProvider)
    }

    @Test fun missingCredentialExcludesProvider() {
        val groq = FakeTransport(response = validFinal)
        val deepseek = FakeTransport(response = validFinal)
        val subject = router(
            listOf("groq" to groq, "deepseek" to deepseek),
            credentials = { if (it == "groq") "" else "valid-test-key" }
        )
        assertEquals(validFinal, subject.ask("", turns("Hello")))
        assertEquals(0, groq.calls)
        assertEquals(1, deepseek.calls)
    }

    @Test fun transportFailureFallsBackToNextProvider() {
        val groq = FakeTransport(failure = IOException("Network unavailable"))
        val deepseek = FakeTransport(response = validFinal)
        val subject = router(listOf("groq" to groq, "deepseek" to deepseek))
        assertEquals(validFinal, subject.ask("", turns("Hello")))
        assertEquals(1, groq.calls)
        assertEquals(1, deepseek.calls)
        assertEquals("deepseek", subject.lastUsedProvider)
    }

    @Test fun invalidModelResponseFallsBack() {
        val groq = FakeTransport(response = "not a JSON decision")
        val deepseek = FakeTransport(response = validFinal)
        val subject = router(listOf("groq" to groq, "deepseek" to deepseek))
        assertEquals(validFinal, subject.ask("", turns("Hello")))
        assertEquals(1, groq.calls)
        assertEquals(1, deepseek.calls)
    }

    @Test fun ordinaryProseIsDisplayedWithoutThrowing() {
        val groq = FakeTransport(response = "A normal explanatory answer.")
        val subject = router(listOf("groq" to groq))
        val result = JSONObject(subject.ask("", turns("Hello")))
        assertEquals("final", result.getString("type"))
        assertEquals("A normal explanatory answer.", result.getString("answer"))
        assertEquals(1, groq.calls)
    }

    @Test fun fencedFinalJsonIsAccepted() {
        val groq = FakeTransport(response = "```json\\n{\\"type\\":\\"final\\",\\"answer\\":\\"OK\\"}\\n```")
        val subject = router(listOf("groq" to groq))
        assertEquals("OK", JSONObject(subject.ask("", turns("Hello"))).getString("answer"))
    }

    @Test fun malformedToolResponseStillFallsBackToAnotherProvider() {
        val groq = FakeTransport(response = "{\\"type\\":\\"tool\\",\\"tool\\":\\"send_sms\\"}")
        val deepseek = FakeTransport(response = validFinal)
        val subject = router(listOf("groq" to groq, "deepseek" to deepseek))
        assertEquals(validFinal, subject.ask("", turns("Hello")))
        assertEquals(1, deepseek.calls)
    }

    @Test fun noEligibleProviderFailsClosed() {
        val groq = FakeTransport(response = validFinal)
        val subject = router(listOf("groq" to groq), enabled = { false })
        assertThrows(AllProvidersUnavailableException::class.java) {
            subject.ask("", turns("Hello"))
        }
        assertEquals(0, groq.calls)
    }

    @Test fun imageRequestNeverFallsBackToTextOnlyModel() {
        val groq = FakeTransport(response = validFinal)
        val subject = router(listOf("groq" to groq))
        assertThrows(VisionProviderUnavailableException::class.java) {
            subject.ask("", turns("[IGNACIO_IMAGE_JPEG_BASE64]"))
        }
        assertEquals(0, groq.calls)
    }

    @Test fun videoRequestNeverFallsBackToTextOnlyModel() {
        val groq = FakeTransport(response = validFinal)
        val subject = router(listOf("groq" to groq))
        assertThrows(VisionProviderUnavailableException::class.java) {
            subject.ask("", turns("[IGNACIO_VIDEO_FRAME]"))
        }
        assertEquals(0, groq.calls)
    }

    @Test fun credentialIsPassedToSelectedTransport() {
        val groq = FakeTransport(response = validFinal)
        val subject = router(
            listOf("groq" to groq),
            credentials = { "isolated-test-credential" }
        )
        subject.ask("", turns("Hello"))
        assertEquals("isolated-test-credential", groq.receivedKey)
    }
}
