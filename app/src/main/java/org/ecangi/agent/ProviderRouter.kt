package org.ecangi.agent
import android.content.Context
import org.json.JSONArray
/** Compatibility transport, still subject to the DeepSeek-only restriction. */
class ProviderRouter(context: Context) : ChatTransport {
    private val router = SmartRouter(context)
    val lastUsedProvider: String? get() = router.lastUsedProvider
    override fun ask(key: String, turns: JSONArray): String = router.ask(key, turns)
}
class ProviderHttpException(val statusCode: Int, val providerName: String, val serverMessage: String = "") :
    Exception("$providerName HTTP $statusCode")
