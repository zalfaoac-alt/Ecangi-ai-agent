package org.ecangi.agent
import android.content.Context
import android.util.Log
import org.json.JSONArray
import kotlinx.coroutines.CancellationException

class VisionProviderUnavailableException : IllegalStateException("Vision is temporarily unavailable in DeepSeek-only mode")
class AllProvidersUnavailableException : IllegalStateException("تعذر الاتصال بمزود DeepSeek. يرجى التحقق من مفتاح API أو حالة الشبكة")
class ProviderBadRequestException(val provider: String) : IllegalArgumentException("$provider HTTP 400: invalid request format")

/** Single-provider inference. No fallback, no other-provider credentials or network calls. */
class SmartRouter(
    context: Context,
    providers: List<Pair<String, ChatTransport>> = defaultProviders(context),
    private val credentialProvider: (String) -> String = { GroqKeyStore(context.applicationContext, "deepseek").read() },
    private val providerEnabled: (String) -> Boolean = { ProviderSettings(context.applicationContext).enabled("deepseek") },
    private val enforceCredentialFormat: Boolean = true
) : ChatTransport {
    private val deepseek: ChatTransport? = providers.firstOrNull { it.first == "deepseek" }?.second
    private val health = ProviderHealthTracker()
    fun providerHealth(): Map<String, ProviderHealth> =
        mapOf("deepseek" to health.status("deepseek", runCatching { credentialProvider("deepseek") }.getOrNull()))
    @Volatile var lastUsedProvider: String? = null
        private set
    companion object {
        fun defaultProviders(context: Context): List<Pair<String, ChatTransport>> = listOf("deepseek" to DeepSeekProvider())
        private val lastSuccessful = java.util.concurrent.atomic.AtomicReference<String?>(null)
        fun currentProvider(): String? = lastSuccessful.get()
    }
    override fun ask(key: String, turns: JSONArray): String {
        val vision = (0 until turns.length()).any {
            val content = turns.optJSONObject(it)?.optString("content").orEmpty()
            content.contains("[IGNACIO_IMAGE_JPEG_BASE64]") || content.contains("[IGNACIO_VIDEO")
        }
        if (vision) throw VisionProviderUnavailableException()
        if (!providerEnabled("deepseek") || deepseek == null) throw AllProvidersUnavailableException()
        val credential = runCatching { credentialProvider("deepseek") }.getOrNull()
        if (credential.isNullOrBlank() || (enforceCredentialFormat && !ApiKeyFormat.isValid("deepseek", credential)))
            throw AllProvidersUnavailableException()
        try {
            val answer = deepseek.ask(credential, turns)
            val normalized = SafeFinalResponse.normalize(answer)
                ?: throw IllegalStateException("Invalid DeepSeek response contract")
            check(ProviderRoutingPolicy.isAgentResponseValid(normalized)) { "Invalid DeepSeek response contract" }
            health.recordSuccess("deepseek")
            ProviderDiagnostics.record("deepseek", "deepseek", "runtime", 200, "Success")
            lastUsedProvider = "deepseek"
            lastSuccessful.set("deepseek")
            return normalized
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            health.recordFailure("deepseek", e, credential)
            val code = (e as? ProviderHttpException)?.statusCode
            ProviderDiagnostics.record("deepseek", "deepseek", "runtime", code, if (code != null) "HTTP $code" else e.javaClass.simpleName)
            Log.w("IgnacioRouter", "DeepSeek failure: " + (if (code != null) "HTTP $code" else e.javaClass.simpleName))
            if (code == 400) throw ProviderBadRequestException("deepseek")
            if (e is IllegalStateException && e.message == "Invalid DeepSeek response contract") throw e
            throw AllProvidersUnavailableException()
        }
    }
}
