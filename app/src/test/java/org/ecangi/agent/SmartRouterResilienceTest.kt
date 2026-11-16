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
    private val valid = """{"type":"final","answer":"Completed"}"""
    private class Fake(private val result: String? = null, private val error: Exception? = null) : ChatTransport {
        var calls = 0
        override fun ask(key: String, turns: JSONArray): String {
            calls++
            error?.let { throw it }
            return requireNotNull(result)
        }
    }
    private fun turns(s: String) = JSONArray().put(JSONObject().put("role", "user").put("content", s))
    private fun router(providers: List<Pair<String, ChatTransport>>, enabled: (String) -> Boolean = { true },
                       keys: (String) -> String = { "test-key" }) =
        SmartRouter(ApplicationProvider.getApplicationContext<Context>(), providers, keys, enabled, false)

    @Test fun onlyDeepSeekRuns() {
        val deepseek = Fake(result = valid)
        val groq = Fake(result = valid)
        val subject = router(listOf("groq" to groq, "deepseek" to deepseek))
        assertEquals(valid, subject.ask("", turns("Hello")))
        assertEquals("deepseek", subject.lastUsedProvider)
        assertEquals(1, deepseek.calls)
        assertEquals(0, groq.calls)
    }
    @Test fun networkFailureNeverFallsBack() {
        val deepseek = Fake(error = IOException("network"))
        val groq = Fake(result = valid)
        val error = assertThrows(AllProvidersUnavailableException::class.java) {
            router(listOf("groq" to groq, "deepseek" to deepseek)).ask("", turns("Hello"))
        }
        assertEquals("تعذر الاتصال بمزود DeepSeek. يرجى التحقق من مفتاح API أو حالة الشبكة", error.message)
        assertEquals(1, deepseek.calls)
        assertEquals(0, groq.calls)
    }
    @Test fun rateLimitAndServerErrorNeverFallback() {
        for (status in listOf(429, 500)) {
            val deepseek = Fake(error = ProviderHttpException(status, "DeepSeek"))
            val groq = Fake(result = valid)
            assertThrows(AllProvidersUnavailableException::class.java) {
                router(listOf("deepseek" to deepseek, "groq" to groq)).ask("", turns("Hello"))
            }
            assertEquals(0, groq.calls)
        }
    }
    @Test fun badRequestIsNotMisreportedAsProviderOutage() {
        val deepseek = Fake(error = ProviderHttpException(400, "DeepSeek"))
        val groq = Fake(result = valid)
        assertThrows(ProviderBadRequestException::class.java) {
            router(listOf("deepseek" to deepseek, "groq" to groq)).ask("", turns("Hello"))
        }
        assertEquals(0, groq.calls)
    }
    @Test fun missingCredentialFailsClosed() {
        val deepseek = Fake(result = valid)
        assertThrows(AllProvidersUnavailableException::class.java) {
            router(listOf("deepseek" to deepseek), keys = { "" }).ask("", turns("Hello"))
        }
        assertEquals(0, deepseek.calls)
    }
    @Test fun visionCannotUseTextOnlyProvider() {
        val deepseek = Fake(result = valid)
        assertThrows(VisionProviderUnavailableException::class.java) {
            router(listOf("deepseek" to deepseek)).ask("", turns("[IGNACIO_IMAGE_JPEG_BASE64]"))
        }
        assertEquals(0, deepseek.calls)
    }
    @Test fun fencedAndEmbeddedJsonAreAccepted() {
        val fenced = Fake(result = "```json\\n" + valid + "\\n```".replace("\\\\n", "\\n"))
        assertEquals(valid, router(listOf("deepseek" to fenced)).ask("", turns("Hello")))
        val embedded = Fake(result = "Result: " + valid)
        assertEquals(valid, router(listOf("deepseek" to embedded)).ask("", turns("Hello")))
    }
    @Test fun plainProseIsNormalizedAndMalformedToolRejected() {
        val prose = Fake(result = "Hello")
        assertEquals("Hello", JSONObject(router(listOf("deepseek" to prose)).ask("", turns("Hello"))).getString("answer"))
        assertThrows(IllegalStateException::class.java) {
            router(listOf("deepseek" to Fake(result = """{"type":"tool","tool":"send_sms"}"""))).ask("", turns("Hello"))
        }
    }
    @Test fun nonDeepSeekProviderIsNeverInvokedEvenWithValidCredentials() {
        val alternative = Fake(result = valid)
        val subject = router(listOf("groq" to alternative, "gemini" to alternative))
        assertThrows(AllProvidersUnavailableException::class.java) {
            subject.ask("", turns("Hello"))
        }
        assertEquals(0, alternative.calls)
    }

}
