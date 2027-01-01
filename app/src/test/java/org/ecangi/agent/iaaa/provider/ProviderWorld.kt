package org.ecangi.agent.iaaa.provider

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.deepmemory.FakePhone
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** One phone and the services it talks to: his settings, keys and meter are the real code, the services answer here. */
internal class ProviderWorld(root: File) : AutoCloseable {
    class Seen(val host: String, val path: String, val key: String, val body: String)

    val phone = FakePhone(root)
    val seen = CopyOnWriteArrayList<Seen>()
    /** What a service says to a chat request; null = it takes the exam of a sound model. */
    var chat: (Seen) -> MockResponse? = { null }
    var french = true
    var keyInfo = """{"data":{"is_management_key":false,"include_byok_in_limit":true,"limit":0,"limit_remaining":0,
        "free_model_daily_requests":{"limit":50,"remaining":50}}}"""
    var catalog = """{"data":[]}"""
    /** The models that keep nothing of a request; null = the service does not say. */
    var keepNothing: String? = null
    /** What happens to a request on its way: nothing, or a failure of the connection. */
    var onTheWay: () -> Unit = {}
    /** False: the phone's sealed storage cannot be opened. */
    var storageOpens = true
    private val server = MockWebServer()

    init {
        phone.start()
        ProviderWire.network = true
        ScreenPolicy.resume(byOwner = true)
        GroqKeyStore.testStorage = { name ->
            val file = if (name == "dynamic_provider_registry") "sealed-registry" else "sealed-keys"
            if (storageOpens) phone.getSharedPreferences(file, 0) else null
        }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val one = Seen(request.getHeader("X-Test-Host").orEmpty(), request.path.orEmpty(),
                    request.getHeader("Authorization").orEmpty().removePrefix("Bearer "), request.body.readUtf8())
                seen += one
                return when {
                    one.path.endsWith("/models") -> MockResponse().setBody(catalog)
                    one.path.endsWith("/zdr") -> keepNothing?.let { MockResponse().setBody(it) }
                        ?: MockResponse().setResponseCode(404)
                    one.path.endsWith("/key") -> MockResponse().setBody(keyInfo)
                    else -> chat(one) ?: exam(one)
                }
            }
        }
        ProviderWire.detour = okhttp3.Interceptor { chain ->
            val asked = chain.request()
            onTheWay()
            chain.proceed(asked.newBuilder().url(server.url(asked.url.encodedPath))
                .header("X-Test-Host", asked.url.host).build())
        }
    }

    private fun exam(one: Seen): MockResponse {
        val messages = JSONObject(one.body).getJSONArray("messages")
        val last = messages.getJSONObject(messages.length() - 1)
        val text = last.optString("content")
        return when {
            last.getString("role") == "tool" ->
                says(JSONObject().put("answer", "المجموع 7782 " + JSONObject(text).getString("receipt"))
                    .toString())
            "exam_add" in text -> reply(JSONObject().put("tool_calls", JSONArray().put(JSONObject().put("id", "e1")
                .put("function", JSONObject().put("name", "exam_add").put("arguments", """{"a":4817,"b":2965}""")))))
            "Répondez" in text && french -> says(text.substringAfter(": "))
            else -> says("ok")
        }
    }

    fun says(text: String, cost: Any? = 0): MockResponse = reply(JSONObject().put("content", text), cost)

    private fun reply(message: JSONObject, cost: Any? = 0) = MockResponse().setBody(JSONObject()
        .put("choices", JSONArray().put(JSONObject().put("message", message)))
        .put("usage", JSONObject().put("cost", cost)).toString())

    val chats: List<Seen> get() = seen.filter { it.path.endsWith("/chat/completions") }

    override fun close() {
        ProviderWire.detour = null
        ProviderWire.network = null
        GroqKeyStore.testStorage = null
        server.shutdown()
        FakePhone.stop()
        ScreenPolicy.resume(byOwner = true)
    }

    companion object {
        const val ROUTER = "https://openrouter.ai/api/v1"
        fun model(name: String, url: String = ROUTER, id: String = "maker/$name:free", price: String = "0") =
            checkNotNull(BackupModel.of(name, url, id, price, price))
        fun talk(text: String = "hello"): JSONArray =
            JSONArray().put(JSONObject().put("role", "user").put("content", text))
    }
}
